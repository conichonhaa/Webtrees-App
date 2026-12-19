package com.genealogie.webtrees

data class MediaFile(
    val filename: String,
    val path: String,
    val sha256: String? = null
)
