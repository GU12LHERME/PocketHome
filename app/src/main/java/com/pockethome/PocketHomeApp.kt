package com.pockethome

import android.app.Application

class PocketHomeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Salva qualquer travamento em arquivo para aparecer no Diagnóstico na próxima abertura.
        Diag.installCrashHandler(this)
        Diag.log("App", "iniciado, versão ${Diag.appVersion(this)}")
        if (Prefs(this).strictMode) Diag.applyStrictMode(true)
    }
}
