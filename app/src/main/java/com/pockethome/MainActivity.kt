package com.pockethome

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.widget.GridView
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private lateinit var grid: GridView
    private lateinit var wallpaper: ImageView
    private lateinit var dim: View
    private lateinit var empty: TextView
    private lateinit var adapter: AppAdapter
    private lateinit var prefs: SharedPreferences

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var loading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = getSharedPreferences("pockethome", MODE_PRIVATE)
        grid = findViewById(R.id.grid)
        wallpaper = findViewById(R.id.wallpaper)
        dim = findViewById(R.id.dim)
        empty = findViewById(R.id.empty)

        adapter = AppAdapter(this)
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, pos, _ -> launch(pos) }
        grid.setOnItemLongClickListener { _, _, pos, _ -> appMenu(pos); true }

        loadWallpaper()
    }

    override fun onResume() {
        super.onResume()
        // Recarrega sempre que volta para a tela inicial: pega apps instalados/removidos.
        loadApps()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    // Botão Voltar não faz nada na tela inicial.
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {}

    // ---------------------------------------------------------------- Controles

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handled = when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> { onPress(event) { launch(grid.selectedItemPosition) }; true }
            KeyEvent.KEYCODE_BUTTON_B -> true // ignora (já estamos no início)
            KeyEvent.KEYCODE_BUTTON_X,
            KeyEvent.KEYCODE_BUTTON_Y -> { onPress(event) { appMenu(grid.selectedItemPosition) }; true }
            KeyEvent.KEYCODE_BUTTON_START,
            KeyEvent.KEYCODE_MENU -> { onPress(event) { launcherMenu() }; true }
            KeyEvent.KEYCODE_BUTTON_L1 -> { onPress(event, repeat = true) { jump(-1) }; true }
            KeyEvent.KEYCODE_BUTTON_R1 -> { onPress(event, repeat = true) { jump(+1) }; true }
            else -> false
        }
        return handled || super.dispatchKeyEvent(event)
    }

    private inline fun onPress(event: KeyEvent, repeat: Boolean = false, action: () -> Unit) {
        if (event.action == KeyEvent.ACTION_DOWN && (repeat || event.repeatCount == 0)) action()
    }

    /** L1/R1: pula uma tela inteira de ícones. */
    private fun jump(direction: Int) {
        if (adapter.count == 0) return
        val cols = grid.numColumns.coerceAtLeast(1)
        val visibleRows = (grid.childCount / cols).coerceAtLeast(1)
        val current = grid.selectedItemPosition.coerceAtLeast(0)
        val target = (current + direction * cols * visibleRows).coerceIn(0, adapter.count - 1)
        grid.setSelection(target)
    }

    // ---------------------------------------------------------------- Apps

    private fun loadApps() {
        if (loading) return
        loading = true
        val keep = adapter.itemOrNull(grid.selectedItemPosition)?.component
        worker.execute {
            val apps = AppRepository.query(this)
            main.post {
                loading = false
                adapter.submit(apps)
                empty.visibility = if (apps.isEmpty()) View.VISIBLE else View.GONE
                val pos = apps.indexOfFirst { it.component == keep }.takeIf { it >= 0 } ?: 0
                if (apps.isNotEmpty()) {
                    grid.setSelection(pos)
                    grid.requestFocus()
                }
            }
        }
    }

    private fun launch(pos: Int) {
        val app = adapter.itemOrNull(pos) ?: return
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(app.component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        try {
            startActivity(intent)
        } catch (e: Exception) {
            toast(getString(R.string.cant_open, app.label))
            loadApps()
        }
    }

    private fun appMenu(pos: Int) {
        val app = adapter.itemOrNull(pos) ?: return
        val items = arrayOf(getString(R.string.open), getString(R.string.app_info))
        AlertDialog.Builder(this)
            .setTitle(app.label)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> launch(pos)
                    1 -> openAppInfo(app.component)
                }
            }
            .show()
    }

    private fun openAppInfo(component: ComponentName) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.fromParts("package", component.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
    }

    // ---------------------------------------------------------------- Menu do launcher

    private fun launcherMenu() {
        val hasWallpaper = prefs.getString(KEY_WALLPAPER, null) != null
        val options = buildList {
            add(getString(R.string.choose_wallpaper) to ::pickWallpaper)
            if (hasWallpaper) add(getString(R.string.remove_wallpaper) to ::removeWallpaper)
            add(getString(R.string.refresh) to ::loadApps)
            add(getString(R.string.android_settings) to ::openSettings)
            add(getString(R.string.choose_home) to ::openHomeSettings)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.app_name)
            .setItems(options.map { it.first }.toTypedArray()) { _, which -> options[which].second() }
            .show()
    }

    private fun openSettings() {
        runCatching { startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun openHomeSettings() {
        runCatching { startActivity(Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { openSettings() }
    }

    // ---------------------------------------------------------------- Papel de parede

    private fun pickWallpaper() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_WALLPAPER)
        } catch (e: Exception) {
            toast(getString(R.string.no_picker))
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_WALLPAPER || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        // Libera a permissão da imagem anterior e guarda a nova de forma permanente.
        prefs.getString(KEY_WALLPAPER, null)?.let { old ->
            runCatching {
                contentResolver.releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        prefs.edit().putString(KEY_WALLPAPER, uri.toString()).apply()
        loadWallpaper()
    }

    private fun removeWallpaper() {
        prefs.getString(KEY_WALLPAPER, null)?.let { old ->
            runCatching {
                contentResolver.releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        prefs.edit().remove(KEY_WALLPAPER).apply()
        showWallpaper(null)
    }

    private fun loadWallpaper() {
        val saved = prefs.getString(KEY_WALLPAPER, null) ?: return showWallpaper(null)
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
                null
            }
            main.post {
                if (bmp == null) {
                    prefs.edit().remove(KEY_WALLPAPER).apply()
                    toast(getString(R.string.wallpaper_error))
                }
                showWallpaper(bmp)
            }
        }
    }

    private fun showWallpaper(bmp: Bitmap?) {
        wallpaper.setImageBitmap(bmp)
        wallpaper.visibility = if (bmp != null) View.VISIBLE else View.GONE
        dim.visibility = wallpaper.visibility
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        private const val REQ_WALLPAPER = 1001
        private const val KEY_WALLPAPER = "wallpaper_uri"
    }
}
