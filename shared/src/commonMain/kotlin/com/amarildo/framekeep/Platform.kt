package com.amarildo.framekeep

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform
