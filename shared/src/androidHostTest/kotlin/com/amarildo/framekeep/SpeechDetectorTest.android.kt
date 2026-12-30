package com.amarildo.framekeep

internal actual suspend fun testWeights() =
    java.io.File("src/commonMain/composeResources/files/silero-16k.bin").readBytes()
