package com.pushplatform.sdk

import android.app.Application

/** Implemented only in the optional transport artifacts. */
interface AndroidChannel {
    interface Callback {
        fun token(value: String)
        fun failed()
    }
    fun start(app: Application, callback: Callback)
}
