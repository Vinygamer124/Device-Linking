package com.wds.storage.rendezvous

/** Trạng thái kết nối Internet của Iroh (tên giữ nguyên từ thời rendezvous để UI không đổi nhiều). */
sealed interface RdvState {
    data object Off : RdvState
    data object Connecting : RdvState
    /** [publicAddr]: 8 ký tự đầu EndpointId của máy này. [nat]: không còn dùng (Iroh tự xử lý). */
    data class Online(val publicAddr: String, val nat: String) : RdvState
    data class Error(val message: String) : RdvState
}
