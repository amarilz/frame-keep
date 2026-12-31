import AVFoundation
import MediaPlayer
import Shared
import UIKit
import UniformTypeIdentifiers

private final class VideoView: UIView {
    override class var layerClass: AnyClass { AVPlayerLayer.self }

    init(player: AVPlayer) {
        super.init(frame: .zero)
        backgroundColor = .black
        let video = layer as! AVPlayerLayer
        video.player = player
        video.videoGravity = .resizeAspect
    }

    required init?(coder: NSCoder) { nil }
}

final class AppleVideo: NSObject, AppleVideoPlatform, UIDocumentPickerDelegate {
    weak var owner: UIViewController?
    weak var model: FrameKeep?
    private let player = AVPlayer()
    private let previewPlayer = AVPlayer()
    private var previewPath: String?
    private var boundary: Any?
    private var endObserver: NSObjectProtocol?
    private var timeObserver: Any?
    private var seeking = false
    private var seekToken = 0
    private var lastSave = ProcessInfo.processInfo.systemUptime
    private var speed: Float = 1
    private var trimEnabled = false
    private var trim: PauseTrimmer?
    private var title = ""
    private var ended = false
    private var wantsPlayback = false

    override init() {
        super.init()
        player.audiovisualBackgroundPlaybackPolicy = .continuesIfPossible
        let audio = AVAudioSession.sharedInstance()
        try? audio.setCategory(.playback, mode: .moviePlayback)
        let commands = MPRemoteCommandCenter.shared()
        commands.skipBackwardCommand.preferredIntervals = [15]
        commands.skipForwardCommand.preferredIntervals = [15]
        commands.previousTrackCommand.isEnabled = false
        commands.nextTrackCommand.isEnabled = false
        commands.togglePlayPauseCommand.isEnabled = false
        commands.togglePlayPauseCommand.addTarget { [weak self] _ in
            guard let self, self.player.currentItem != nil else { return .noSuchContent }
            DispatchQueue.main.async { [weak self] in self?.model?.togglePlayback() }
            return .success
        }
        commands.playCommand.addTarget { [weak self] _ in
            guard let self, self.player.currentItem != nil else { return .commandFailed }
            self.play(speed: self.speed)
            return .success
        }
        commands.pauseCommand.addTarget { [weak self] _ in
            self?.pause()
            return .success
        }
        commands.skipBackwardCommand.addTarget { [weak self] _ in
            guard let self else { return .commandFailed }
            self.seek(positionMs: self.positionMs - 15000)
            return .success
        }
        commands.skipForwardCommand.addTarget { [weak self] _ in
            guard let self else { return .commandFailed }
            self.seek(positionMs: self.positionMs + 15000)
            return .success
        }
        commands.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let event = event as? MPChangePlaybackPositionCommandEvent else { return .commandFailed }
            self?.seek(positionMs: Int64(event.positionTime * 1000))
            return .success
        }
        timeObserver = player.addPeriodicTimeObserver(forInterval: CMTime(seconds: 1, preferredTimescale: 1000),
                                                       queue: .main) { [weak self] _ in
            guard let self else { return }
            self.sampleSavings()
            self.publish()
        }
    }

    deinit {
        if let timeObserver { player.removeTimeObserver(timeObserver) }
        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }
        if let boundary { previewPlayer.removeTimeObserver(boundary) }
    }

    func pickVideo() {
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.movie], asCopy: false)
        picker.delegate = self
        owner?.present(picker, animated: true)
    }

    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        guard let url = urls.first, let model else { return }
        let scoped = url.startAccessingSecurityScopedResource()
        model.importVideo(name: url.lastPathComponent, path: url.path) { _ in
            if scoped { url.stopAccessingSecurityScopedResource() }
        }
    }

    func inspect(path: String) -> Int64 {
        let asset = AVURLAsset(url: URL(fileURLWithPath: path))
        guard !asset.tracks(withMediaType: .video).isEmpty,
              asset.duration.seconds.isFinite else { return 0 }
        return Int64(asset.duration.seconds * 1000)
    }

    func surface(preview: Bool) -> UIView {
        VideoView(player: preview ? previewPlayer : player)
    }

    func thumbnail(path: String, midpointMs: Int64) -> UIView {
        let view = UIImageView()
        view.contentMode = .scaleAspectFill
        view.clipsToBounds = true
        let asset = AVURLAsset(url: URL(fileURLWithPath: path))
        let generator = AVAssetImageGenerator(asset: asset)
        generator.appliesPreferredTrackTransform = true
        generator.maximumSize = CGSize(width: 200, height: 150)
        generator.requestedTimeToleranceBefore = .zero
        generator.requestedTimeToleranceAfter = .zero
        let midpoint = time(midpointMs)
        Task { [weak view] in
            guard let result = try? await generator.image(at: midpoint) else { return }
            await MainActor.run { view?.image = UIImage(cgImage: result.image) }
        }
        return view
    }

    private func time(_ ms: Int64) -> CMTime { CMTime(value: ms, timescale: 1000) }

    func open(path: String, title: String, positionMs: Int64, speed: Float) {
        close()
        self.title = title
        let item = AVPlayerItem(url: URL(fileURLWithPath: path))
        item.audioTimePitchAlgorithm = .timeDomain
        player.replaceCurrentItem(with: item)
        updateTrim()
        MPRemoteCommandCenter.shared().togglePlayPauseCommand.isEnabled = true
        endObserver = NotificationCenter.default.addObserver(forName: .AVPlayerItemDidPlayToEndTime,
            object: item, queue: .main) { [weak self] _ in
                self?.ended = true
                self?.pause()
            }
        seek(positionMs: positionMs)
        play(speed: speed)
    }

    private func sampleSavings() {
        guard wantsPlayback, let savings = model?.savings else { return }
        savings.advance(positionMs: positionMs, skippedMs: 0)
        let now = ProcessInfo.processInfo.systemUptime
        if now - lastSave >= 5 {
            savings.save()
            lastSave = now
        }
    }

    func play(speed: Float) {
        sampleSavings()
        if ended { seek(positionMs: 0) }
        self.speed = speed
        try? AVAudioSession.sharedInstance().setActive(true)
        if !seeking { model?.savings.start(positionMs: positionMs, speed: speed) }
        wantsPlayback = true
        player.playImmediately(atRate: speed)
        publish()
    }

    func setTrimEnabled(enabled: Bool) {
        trimEnabled = enabled
        updateTrim()
    }

    private func updateTrim() {
        trim?.detach()
        trim = nil
        guard trimEnabled, let item = player.currentItem else { return }
        trim = PauseTrimmer(player: player, item: item) { [weak self] target in
            guard let self, !self.seeking else { return }
            self.move(to: target, skip: true)
        }
    }

    func pause() {
        sampleSavings()
        model?.savings.stop()
        wantsPlayback = false
        trim?.reset()
        player.pause()
        publish()
    }

    func seek(positionMs: Int64) {
        let duration = player.currentItem?.duration.seconds ?? 0
        let end = duration.isFinite && duration > 0 ? Int64(duration * 1000) : Int64.max
        let target = min(end, max(0, positionMs))
        trim?.reset()
        ended = target == end
        move(to: time(target), skip: false)
        publish()
    }

    private func move(to target: CMTime, skip: Bool) {
        sampleSavings()
        let start = positionMs
        let rate = speed
        seeking = true
        seekToken += 1
        let token = seekToken
        model?.savings.suspendTracking()
        player.seek(to: target, toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] finished in
            DispatchQueue.main.async {
                guard let self, self.seekToken == token, let savings = self.model?.savings else { return }
                self.seeking = false
                if finished && skip {
                    savings.start(positionMs: start, speed: rate)
                    savings.advance(positionMs: self.positionMs, skippedMs: self.positionMs - start)
                }
                if self.wantsPlayback {
                    savings.start(positionMs: self.positionMs, speed: self.speed)
                } else {
                    savings.stop()
                }
            }
        }
    }

    func close() {
        sampleSavings()
        model?.savings.stop()
        seekToken += 1
        seeking = false
        trim?.detach()
        trim = nil
        MPRemoteCommandCenter.shared().togglePlayPauseCommand.isEnabled = false
        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }
        endObserver = nil
        player.pause()
        player.replaceCurrentItem(with: nil)
        ended = false
        wantsPlayback = false
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
    }

    var positionMs: Int64 {
        let seconds = player.currentTime().seconds
        return seconds.isFinite ? Int64(seconds * 1000) : 0
    }

    var playing: Bool { wantsPlayback && !ended }
    var completed: Bool { ended }

    private func publish() {
        guard let item = player.currentItem else { return }
        let duration = item.duration.seconds
        MPNowPlayingInfoCenter.default().nowPlayingInfo = [
            MPMediaItemPropertyTitle: title,
            MPMediaItemPropertyPlaybackDuration: duration.isFinite ? duration : 0,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: Double(positionMs) / 1000,
            MPNowPlayingInfoPropertyPlaybackRate: playing ? speed : 0
        ]
    }

    func preview(path: String, startMs: Int64, endMs: Int64, loop: Bool) {
        if previewPath != path {
            previewPath = path
            previewPlayer.replaceCurrentItem(with: AVPlayerItem(url: URL(fileURLWithPath: path)))
        }
        if let boundary { previewPlayer.removeTimeObserver(boundary) }
        boundary = nil
        previewPlayer.pause()
        let start = time(startMs)
        previewPlayer.seek(to: start, toleranceBefore: .zero, toleranceAfter: .zero)
        guard loop else { return }
        boundary = previewPlayer.addBoundaryTimeObserver(forTimes: [NSValue(time: time(endMs))],
            queue: .main) { [weak self] in
                self?.previewPlayer.seek(to: start, toleranceBefore: .zero, toleranceAfter: .zero)
                self?.previewPlayer.play()
            }
        previewPlayer.play()
    }

    func stopPreview() {
        if let boundary { previewPlayer.removeTimeObserver(boundary) }
        boundary = nil
        previewPlayer.pause()
        previewPlayer.replaceCurrentItem(with: nil)
        previewPath = nil
    }

    func export(path: String, output: String, startMs: Int64, endMs: Int64, compress: Bool,
                finished: @escaping (KotlinBoolean) -> Void) {
        let asset = AVURLAsset(url: URL(fileURLWithPath: path))
        let preset = compress ? AVAssetExportPreset640x480 : AVAssetExportPresetHighestQuality
        guard let session = AVAssetExportSession(asset: asset, presetName: preset) else {
            finished(KotlinBoolean(bool: false))
            return
        }
        session.timeRange = CMTimeRange(start: time(startMs), end: time(endMs))
        session.outputURL = URL(fileURLWithPath: output)
        session.outputFileType = .mp4
        session.exportAsynchronously {
            DispatchQueue.main.async { finished(KotlinBoolean(bool: session.status == .completed)) }
        }
    }
}
