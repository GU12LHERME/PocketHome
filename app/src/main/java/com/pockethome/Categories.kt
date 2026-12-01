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

    fun categorize(ai: ApplicationInfo, label: String): Category {
        val pkg = ai.packageName.lowercase()
        val name = label.lowercase()
        fun has(words: List<String>) = words.any { it in pkg }
        fun nameHas(words: List<String>) = words.any { it in name }

        if (has(EMULATORS)) return Category.EMULATORS
        if (has(STREAMING_GAMES)) return Category.GAMES
        if (has(GOV)) return Category.GOV
        if (has(FINANCE)) return Category.FINANCE
        if (has(SHOPPING)) return Category.SHOPPING

        @Suppress("DEPRECATION")
        if (ai.flags and ApplicationInfo.FLAG_IS_GAME != 0) return Category.GAMES
        when (ai.category) {
            ApplicationInfo.CATEGORY_GAME -> return Category.GAMES
            ApplicationInfo.CATEGORY_AUDIO -> return Category.MUSIC
            ApplicationInfo.CATEGORY_VIDEO -> return Category.VIDEO
            ApplicationInfo.CATEGORY_IMAGE -> return Category.PHOTOS
            ApplicationInfo.CATEGORY_SOCIAL -> return Category.SOCIAL
            ApplicationInfo.CATEGORY_MAPS -> return Category.TRAVEL
            ApplicationInfo.CATEGORY_PRODUCTIVITY -> return Category.PRODUCTIVITY
            ApplicationInfo.CATEGORY_NEWS -> return Category.OTHER
        }
        if (Build.VERSION.SDK_INT >= 31 && ai.category == ApplicationInfo.CATEGORY_ACCESSIBILITY) return Category.TOOLS

        if (has(SOCIAL)) return Category.SOCIAL
        if (has(VIDEO)) return Category.VIDEO
        if (has(MUSIC)) return Category.MUSIC
        if (has(PHOTOS) || nameHas(listOf("câmera", "galeria", "fotos"))) return Category.PHOTOS
        if (has(TRAVEL)) return Category.TRAVEL
        if (has(PRODUCTIVITY)) return Category.PRODUCTIVITY
        if (has(TOOLS) || nameHas(listOf("configurações", "calculadora", "relógio", "arquivos", "gravador"))) return Category.TOOLS
        if (ai.flags and ApplicationInfo.FLAG_SYSTEM != 0) return Category.TOOLS
        return Category.OTHER
    }
}
