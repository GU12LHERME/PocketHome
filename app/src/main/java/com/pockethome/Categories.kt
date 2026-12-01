package com.pockethome

import android.content.pm.ApplicationInfo
import android.os.Build

/** Categorias (gêneros) dos apps. A ordem aqui é a ordem das abas. */
enum class Category(val label: String) {
    GAMES("Jogos"),
    EMULATORS("Emuladores"),
    SOCIAL("Social"),
    VIDEO("Vídeo"),
    MUSIC("Música"),
    PHOTOS("Fotos"),
    PRODUCTIVITY("Produtividade"),
    FINANCE("Finanças"),
    SHOPPING("Compras"),
    TRAVEL("Mapas e transporte"),
    GOV("Governo"),
    TOOLS("Ferramentas"),
    OTHER("Outros"),
}

/**
 * Descobre a categoria de um app:
 * 1. emuladores e frontends conhecidos (pelo pacote);
 * 2. governo, bancos e compras (o Android não tem essas categorias);
 * 3. a categoria que o próprio app declara para o Android (jogo, música, vídeo, fotos...);
 * 4. palavras no nome do pacote ou no nome do app;
 * 5. apps do sistema vão para Ferramentas; o resto para Outros.
 * O usuário pode corrigir qualquer app (X → Categoria).
 */
object Categorizer {

    private val EMULATORS = listOf(
        "retroarch", "dolphinemu", "ppsspp", "aethersx2", "nethersx2", "stenzek", "duckstation", "yuzu",
        "sudachi", "citron", "eden_emu", "dev.eden", "torzu", "skyline", "strato", "citra", "lime3ds", "azahar",
        "mupen64", "melonds", "drastic", "redream", "flycast", "vita3k", "winlator", "gamehub", "mobox",
        "daijishou", "es_de", "mgba", "lemuroid", "pizzaboy", "dbtecno", "snes9x", "mame4droid", "scummvm",
        "ryujinx", "cemu", "xemu", "rpcs3", "explusalpha", "fastemulator", "dsemu", "emulator", "beacon.launcher",
        "armsx2", "pcsx2", "purei", "yabasanshiro", "reicast", "openbor", "swanstation", "mednafen", "fceux",
        "nostalgiaemulators", "johnemulators", "suyu", "sumi", "uzuy", "kenji", "mandarine", "panda3ds",
        "box64", "exagear", "ludashi", "pegasus_frontend", "pegasus.frontend", "retroidlauncher",
    )

    private val GOV = listOf(
        "br.gov", ".gov.", "govbr", "gov.br", "serpro", "br.jus", "tse.", "dataprev", "meuinss", "detran",
        "receitafederal", "conectesus", "ctps",
    )
    private val FINANCE = listOf(
        "nubank", "com.nu.", "caixa", "bradesco", "itau", "santander", "bancodobrasil", "bb.android", "intermedium",
        "picpay", "mercadopago", "c6bank", "pagbank", "pagseguro", "neon", "banco", "bank", "wallet", "binance",
        "nomad", "wise", "paypal", "serasa", "sicredi", "sicoob", "btg", "xpi", "rico.", "clear.",
    )
    private val SHOPPING = listOf(
        "aliexpress", "mercadolibre", "mercadolivre", "amazon.mshop", "shopee", "shein", "temu", "luizalabs",
        "magalu", "americanas", "casasbahia", "ifood", "rappi", "olx", "ebay", "kabum", "netshoes", "zedelivery",
    )
    private val SOCIAL = listOf(
        "whatsapp", "telegram", "instagram", "facebook", "orca", "discord", "tiktok", "musically", "twitter",
        "snapchat", "reddit", "linkedin", "signal", "kwai", "pinterest", "messaging", "mms", "bluesky", "threads",
        "messenger", "skype",
    )
    private val VIDEO = listOf(
        "youtube", "netflix", "avod", "primevideo", "disney", "hbo", "wbd", "globoplay", "twitch", "vlc",
        "mxtech", "crunchyroll", "paramount", "starplus", "pluto", "kodi", "capcut", "video", "stremio",
    )
    private val MUSIC = listOf(
        "spotify", "deezer", "soundcloud", "music", "musica", "shazam", "audio", "podcast", "tidal", "soundcore",
        "radio", "palcomp3", "amazonmp3",
    )
    private val PHOTOS = listOf(
        "photos", "gallery", "galeria", "camera", "snapseed", "lightroom", "picsart", "vsco", "wallpaper",
    )
    private val TRAVEL = listOf(
        "maps", "waze", "ubercab", "uber", "taxis99", "indrive", "airbnb", "booking", "decolar", "latam",
        "moovit", "cittamobi", "transit", "blablacar",
    )
    private val PRODUCTIVITY = listOf(
        "android.gm", "gmail", "outlook", "docs", "sheets", "slides", "office", "notion", "android.keep", "notes",
        "calendar", "agenda", "openai", "chatgpt", "anthropic", "claude", "bard", "gemini", "copilot", "translate",
        "zoom", "teams", "meet", "email", "trello", "evernote", "pdf", "drive",
    )
    private val TOOLS = listOf(
        "settings", "calculator", "calculadora", "deskclock", "clock", "files", "filemanager", "documentsui",
        "download", "zarchiver", "anydesk", "teamviewer", "vpn", "security", "cleaner", "launcher", "keyboard",
        "inputmethod", "chrome", "opera", "firefox", "brave", "browser", "contacts", "dialer", "phone",
        "themes", "compass", "weather", "flashlight", "recorder", "scanner", "idm", "fdm", "termux",
    )

    private val STREAMING_GAMES = listOf("steamlink", "moonlight", "xcloud", "gamepass", "geforcenow", "playstation")

    fun categorize(ai: ApplicationInfo, label: String): Category = explain(ai, label).first

    /** Categoria e o motivo (qual regra decidiu), para o relatório de categorias. */
    fun explain(ai: ApplicationInfo, label: String): Pair<Category, String> {
        val pkg = ai.packageName.lowercase()
        val name = label.lowercase()
        fun hit(words: List<String>) = words.firstOrNull { it in pkg }
        fun nameHit(words: List<String>) = words.firstOrNull { it in name }

        hit(EMULATORS)?.let { return Category.EMULATORS to "emulador conhecido (\"$it\")" }
        hit(STREAMING_GAMES)?.let { return Category.GAMES to "jogo por streaming (\"$it\")" }
        hit(GOV)?.let { return Category.GOV to "governo (\"$it\")" }
        hit(FINANCE)?.let { return Category.FINANCE to "banco/finanças (\"$it\")" }
        hit(SHOPPING)?.let { return Category.SHOPPING to "loja (\"$it\")" }

        @Suppress("DEPRECATION")
        if (ai.flags and ApplicationInfo.FLAG_IS_GAME != 0) return Category.GAMES to "app se declara jogo (isGame)"
        val declared = when (ai.category) {
            ApplicationInfo.CATEGORY_GAME -> Category.GAMES
            ApplicationInfo.CATEGORY_AUDIO -> Category.MUSIC
            ApplicationInfo.CATEGORY_VIDEO -> Category.VIDEO
            ApplicationInfo.CATEGORY_IMAGE -> Category.PHOTOS
            ApplicationInfo.CATEGORY_SOCIAL -> Category.SOCIAL
            ApplicationInfo.CATEGORY_MAPS -> Category.TRAVEL
            ApplicationInfo.CATEGORY_PRODUCTIVITY -> Category.PRODUCTIVITY
            ApplicationInfo.CATEGORY_NEWS -> Category.OTHER
            else -> if (Build.VERSION.SDK_INT >= 31 && ai.category == ApplicationInfo.CATEGORY_ACCESSIBILITY) Category.TOOLS else null
        }
        declared?.let { return it to "categoria declarada ao Android (${ai.category})" }

        hit(SOCIAL)?.let { return Category.SOCIAL to "palavra no pacote (\"$it\")" }
        hit(VIDEO)?.let { return Category.VIDEO to "palavra no pacote (\"$it\")" }
        hit(MUSIC)?.let { return Category.MUSIC to "palavra no pacote (\"$it\")" }
        (hit(PHOTOS) ?: nameHit(listOf("câmera", "galeria", "fotos")))?.let { return Category.PHOTOS to "palavra (\"$it\")" }
        hit(TRAVEL)?.let { return Category.TRAVEL to "palavra no pacote (\"$it\")" }
        hit(PRODUCTIVITY)?.let { return Category.PRODUCTIVITY to "palavra no pacote (\"$it\")" }
        (hit(TOOLS) ?: nameHit(listOf("configurações", "calculadora", "relógio", "arquivos", "gravador")))
            ?.let { return Category.TOOLS to "palavra (\"$it\")" }
        if (ai.flags and ApplicationInfo.FLAG_SYSTEM != 0) return Category.TOOLS to "app do sistema"
        return Category.OTHER to "nenhuma regra (sem categoria declarada)"
    }
}
