package com.pockethome

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.AdapterView
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import java.util.concurrent.Executors

/* Papel de parede: escolher, carregar (com novas tentativas), mostrar e remover. */

internal fun MainActivity.pickWallpaper() {
    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .setType("image/*")
    try {
        @Suppress("DEPRECATION")
        startActivityForResult(intent, MainActivity.REQ_WALLPAPER)
    } catch (e: Exception) {
        toast(getString(R.string.no_picker))
    }
}

internal fun MainActivity.releaseWallpaperPermission() {
    prefs.wallpaperUri?.let { old ->
        runCatching {
            contentResolver.releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}

internal fun MainActivity.removeWallpaper() {
    wallpaperGeneration++
    wallpaperLoading = false
    wallpaperFailures = 0
    releaseWallpaperPermission()
    prefs.wallpaperUri = null
    wallpaperColor = null
    showWallpaper(null)
    applyAmbient()
}

internal fun MainActivity.loadWallpaper(userPicked: Boolean = false) {
    val saved = prefs.wallpaperUri ?: return showWallpaper(null)
    wallpaperLoading = true
    val generation = ++wallpaperGeneration
    val metrics = resources.displayMetrics
    val maxSide = maxOf(metrics.widthPixels, metrics.heightPixels)
    worker.execute {
        val bmp: Bitmap? = try {
            val source = ImageDecoder.createSource(contentResolver, Uri.parse(saved))
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                // Reduz imagens enormes para o tamanho da tela (economiza memória).
                val largest = maxOf(info.size.width, info.size.height)
                var sample = 1
                while (largest / (sample * 2) >= maxSide) sample *= 2
                decoder.setTargetSampleSize(sample)
            }
        } catch (e: Exception) {
            Diag.error("Papel de parede", "não carregou", e)
            null
        }
        // Cor principal do papel de parede (para o fundo dinâmico), numa cópia bem pequena.
        val color = if (bmp == null) null else runCatching {
            val small = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, Uri.parse(saved))) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val largest = maxOf(info.size.width, info.size.height)
                var sample = 1
                while (largest / (sample * 2) >= 64) sample *= 2
                d.setTargetSampleSize(sample)
            }
            IconRenderer.dominantColor(small).also { small.recycle() }
        }.getOrNull()
        main.post {
            if (isDestroyed || isFinishing || generation != wallpaperGeneration || prefs.wallpaperUri != saved) {
                bmp?.recycle()
                return@post
            }
            wallpaperLoading = false
            if (bmp == null) wallpaperFailures++ else wallpaperFailures = 0
            if (bmp == null && userPicked) {
                // Só esquece a imagem se ela acabou de ser escolhida e não abriu.
                // Falhas depois (arquivo temporariamente indisponível) tentam de novo.
                releaseWallpaperPermission()
                prefs.wallpaperUri = null
                toast(getString(R.string.wallpaper_error))
            }
            wallpaperColor = color
            showWallpaper(bmp)
            applyAmbient()
        }
    }
}

internal fun MainActivity.showWallpaper(bmp: Bitmap?) {
    wallpaper.setImageBitmap(bmp)
    wallpaper.visibility = if (bmp != null) View.VISIBLE else View.GONE
    dim.visibility = wallpaper.visibility
    adapter.shadow = bmp != null
    adapter.notifyDataSetChanged()
}
