package com.xingyue.zhiyi.service

/** 服务对外暴露的运行状态，供界面展示 */
sealed interface ServiceState {
    data object Idle : ServiceState
    data object Capturing : ServiceState
    data object Recognizing : ServiceState
    data object Translating : ServiceState
    data object NoText : ServiceState

    /** 正在查某个词的释义 */
    data class LookingUp(val word: String) : ServiceState
    data class Done(val text: String) : ServiceState
    data class Error(val message: String) : ServiceState
}
