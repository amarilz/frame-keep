package com.amarildo.framekeep

import framekeep.shared.generated.resources.Res

internal actual suspend fun testWeights() = Res.readBytes("files/silero-16k.bin")
