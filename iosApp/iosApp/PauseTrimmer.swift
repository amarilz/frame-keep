import AVFoundation

/// AVPlayer owns the video clock. Read just enough PCM to decide the current run,
/// then seek both tracks once. A quiet run can span multiple decoder buffers.
final class PauseTrimmer {
    private weak var player: AVPlayer?
    private let asset: AVAsset
    private let queue = DispatchQueue(label: "framekeep.trim", qos: .userInitiated)
    private var observer: Any?
    private var reader: PauseReader?
    private var generation = 0
    private var reading = false
    private var seeking = false

    init(player: AVPlayer, item: AVPlayerItem) {
        self.player = player
        asset = item.asset
        observer = player.addPeriodicTimeObserver(forInterval: CMTime(value: 40, timescale: 1000),
            queue: .main) { [weak self] time in self?.advance(time.seconds) }
    }

    func reset() {
        generation += 1
        reader?.cancel()
        reader = nil
        reading = false
        seeking = false
    }

    func detach() {
        reset()
        if let observer { player?.removeTimeObserver(observer) }
        observer = nil
    }

    private func advance(_ position: Double) {
        guard let player, player.rate > 0, !reading, !seeking, position.isFinite else { return }
        let source = reader ?? PauseReader(asset: asset, start: position)
        reader = source
        let token = generation
        reading = true
        queue.async { [weak self] in
            let run = source.nextPause(through: position + 0.1)
            DispatchQueue.main.async {
                guard let self, self.generation == token else { return }
                self.reading = false
                guard let player = self.player, player.rate > 0, let run,
                      player.currentTime().seconds >= run.lowerBound,
                      player.currentTime().seconds < run.upperBound else { return }
                self.seeking = true
                player.seek(to: CMTime(seconds: run.upperBound, preferredTimescale: 48000),
                            toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] _ in
                    DispatchQueue.main.async {
                        guard let self, self.generation == token else { return }
                        self.seeking = false
                    }
                }
            }
        }
    }
}

private final class PauseReader {
    private let asset: AVAsset
    private let initialTime: Double
    private let lock = NSLock()
    private var cancelled = false
    private var reader: AVAssetReader?
    private var output: AVAssetReaderTrackOutput?
    private var samples = [Int16]()
    private var rate = 0.0
    private var channels = 0
    private var frame = 0
    private var blockStart = 0.0
    private var windowStart = 0.0
    private var windowCount = 0
    private var energy = 0.0
    private var quietStart: Double?
    private var quietWindows = 0
    private var pause: Range<Double>?
    private var finished = false

    init(asset: AVAsset, start: Double) {
        self.asset = asset
        initialTime = start
    }

    func cancel() {
        lock.lock()
        cancelled = true
        lock.unlock()
    }

    private var running: Bool {
        lock.lock()
        defer { lock.unlock() }
        return !cancelled
    }

    private func prepare() -> Bool {
        guard let track = asset.tracks(withMediaType: .audio).first,
              let source = try? AVAssetReader(asset: asset) else { return false }
        let audio = AVAssetReaderTrackOutput(track: track, outputSettings: [
            AVFormatIDKey: kAudioFormatLinearPCM,
            AVLinearPCMBitDepthKey: 16,
            AVLinearPCMIsFloatKey: false,
            AVLinearPCMIsBigEndianKey: false,
            AVLinearPCMIsNonInterleaved: false
        ])
        guard source.canAdd(audio) else { return false }
        source.add(audio)
        source.timeRange = CMTimeRange(start: CMTime(seconds: initialTime, preferredTimescale: 48000),
                                       end: asset.duration)
        guard source.startReading() else { return false }
        reader = source
        output = audio
        return true
    }

    private func readBlock() -> Bool {
        guard let sample = output?.copyNextSampleBuffer(),
              let block = CMSampleBufferGetDataBuffer(sample),
              let format = CMSampleBufferGetFormatDescription(sample),
              let description = CMAudioFormatDescriptionGetStreamBasicDescription(format) else { return false }
        rate = description.pointee.mSampleRate
        channels = Int(description.pointee.mChannelsPerFrame)
        blockStart = CMSampleBufferGetPresentationTimeStamp(sample).seconds
        frame = 0
        let bytes = CMBlockBufferGetDataLength(block)
        guard rate > 0, channels > 0, blockStart.isFinite, bytes > 0, bytes % (channels * 2) == 0 else { return false }
        if samples.count != bytes / 2 { samples = Array(repeating: 0, count: bytes / 2) }
        return samples.withUnsafeMutableBytes {
            CMBlockBufferCopyDataBytes(block, atOffset: 0, dataLength: bytes, destination: $0.baseAddress!) == noErr
        }
    }

    func nextPause(through horizon: Double) -> Range<Double>? {
        if let pause, horizon < pause.upperBound { return pause }
        pause = nil
        guard !finished else { return nil }
        if reader == nil && !prepare() { finished = true; return nil }
        while running {
            if frame * channels >= samples.count && !readBlock() {
                finished = true
                if reader?.status == .completed, let start = quietStart, quietWindows >= 4 {
                    pause = start..<asset.duration.seconds
                }
                return pause
            }
            let time = blockStart + Double(frame) / rate
            if time > horizon && quietWindows < 4 { return nil }
            if windowCount == 0 { windowStart = time }
            let offset = frame * channels
            frame += 1
            for channel in 0..<channels {
                let value = Double(samples[offset + channel])
                energy += value * value
            }
            windowCount += 1
            guard windowCount == 1152 else { continue }
            // Compare mean square directly to the squared RMS threshold on the PCM16 scale.
            let quiet = energy < Double(windowCount * channels) * (0.005 * 32768) * (0.005 * 32768)
            energy = 0
            windowCount = 0
            if quiet {
                if quietWindows == 0 { quietStart = windowStart }
                quietWindows += 1
            } else {
                if let start = quietStart, quietWindows >= 4 {
                    pause = start..<windowStart
                }
                quietWindows = 0
                quietStart = nil
                if pause != nil { return pause }
            }
        }
        reader?.cancelReading()
        return nil
    }
}
