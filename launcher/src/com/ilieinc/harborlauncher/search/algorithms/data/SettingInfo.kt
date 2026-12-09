package com.ilieinc.harborlauncher.search.algorithms.data

data class SettingInfo(
    val id: String,
    val name: String,
    val action: String,
    val requiresUri: Boolean = false,
    val label: String? = null, // [Harbor] readable page name from the settings index
)
