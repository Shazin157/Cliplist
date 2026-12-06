package com.cliplist.app

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object Main : NavKey

@Serializable data class Detail(val sourceId: Long) : NavKey

@Serializable data object Settings : NavKey

@Serializable data object Chat : NavKey
