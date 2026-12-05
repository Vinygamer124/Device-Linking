package com.wds.storage.network

import kotlinx.coroutines.flow.MutableStateFlow

object NetDiag {
    val last = MutableStateFlow<String?>(null)
}
