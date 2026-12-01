package com.pockethome

import android.app.Application

class PocketHomeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Diag.appStart = android.os.SystemClock.elapsedRealtime()
        // Salva qualquer travamento em arquivo para aparecer no Diagnóstico na próxima abertura.
        Diag.installCrashHandler(this)
        Diag.log("App", "iniciado, versão ${Diag.appVersion(this)}")
        // Leituras de disco fora da thread principal.
        Thread {
            Diag.checkCrash(this)
            if (Prefs(this).strictMode) android.os.Handler(mainLooper).post { Diag.applyStrictMode(true) }
        }.start()
    }
}
