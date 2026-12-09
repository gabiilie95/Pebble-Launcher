package com.ilieinc.harborlauncher.layoutimport.core

/**
 * OCR output for four real Pixel home screen screenshots (1280×2856, 4 columns), shaped the way ML
 * Kit returns it: one line per run of text on a baseline, with its words. Positions were measured
 * on the screenshots. Widget text is included as it appears (At a Glance, clocks, weather, a
 * finance widget, a VPN widget, a contacts widget with names replaced), as is text drawn inside
 * icons. Dock icons and the search bar carry no text.
 */
object PixelScreenshotsFixture {
    const val WIDTH = 1280
    const val HEIGHT = 2856

    private val columnX = listOf(186f, 489f, 791f, 1093f)
    private fun rowY(row: Int) = 491f + 329f * row
    private const val LABEL_H = 40f
    private const val CHAR_W = 21f

    /** A line laid out word by word from its left edge. */
    private fun line(text: String, left: Float, top: Float, height: Float, charW: Float = height * 0.53f): OcrLine {
        var x = left
        val words = text.split(' ').map { w ->
            val box = Box(x, top, x + w.length * charW, top + height)
            x = box.right + charW * 0.6f
            TextLine(w, box)
        }
        return OcrLine(text, Box(left, top, words.last().box.right, top + height), words)
    }

    private fun label(text: String, col: Int, row: Int): OcrLine {
        val width = text.length * CHAR_W
        return line(text, columnX[col] - width / 2f, rowY(row) - LABEL_H / 2f, LABEL_H, CHAR_W)
    }

    private val statusBar = line("7:22", 83f, 70f, 40f)

    /** Expected cells of the app and folder labels, per page. */
    val expected: List<Map<String, Cell>> = listOf(
        mapOf(
            "Duolingo" to Cell(0, 3), "Sound & vibr..." to Cell(1, 3), "Claude" to Cell(2, 3), "Entertainment" to Cell(3, 3),
            "Google" to Cell(0, 4), "Lowe's" to Cell(1, 4), "DOOR" to Cell(2, 4), "Music" to Cell(3, 4),
            "Photos" to Cell(0, 5), "Mail" to Cell(1, 5), "YouTube" to Cell(2, 5), "Play Store" to Cell(3, 5),
        ),
        mapOf(
            "Reddit" to Cell(0, 0), "Roomba Ho..." to Cell(1, 0), "Teamup" to Cell(2, 0),
            "Steam" to Cell(0, 1), "Okta Verify" to Cell(2, 1), "Citizen" to Cell(3, 1),
            "Finance" to Cell(0, 2), "TrainTime" to Cell(1, 2), "Citymapper" to Cell(2, 2), "GitHub" to Cell(3, 2),
            "Teams" to Cell(0, 3), "NCQuickPass" to Cell(1, 3), "Credit Karma" to Cell(2, 3), "Now Playing" to Cell(3, 3),
            "Guild Wars" to Cell(0, 4), "Tailscale" to Cell(1, 4), "Tether" to Cell(2, 4), "Discord" to Cell(3, 4),
            "CATS-Pass" to Cell(0, 5), "NordVPN" to Cell(1, 5), "Proton" to Cell(2, 5), "Shop" to Cell(3, 5),
        ),
        mapOf(
            "POV" to Cell(0, 3), "Walmart" to Cell(1, 3), "Depop" to Cell(2, 3), "Last Asylum: ..." to Cell(3, 3),
            "Salvage Empi..." to Cell(0, 4), "Costco" to Cell(1, 4), "Alight Mobile" to Cell(2, 4), "Smart Switch" to Cell(3, 4),
            "Eventbrite" to Cell(0, 5), "TheoTown" to Cell(1, 5), "OpenTable" to Cell(2, 5), "Toast Local" to Cell(3, 5),
        ),
        mapOf(
            "MBTA Go" to Cell(0, 0), "Bounce" to Cell(1, 0), "Boston Seap..." to Cell(2, 0), "mTicket" to Cell(3, 0),
            "Airbnb" to Cell(0, 1), "Twitch" to Cell(1, 1), "Duo Mobile" to Cell(2, 1), "Meta Horizon" to Cell(3, 1),
            "Police Chief" to Cell(0, 2), "Azeroth" to Cell(1, 2), "ntfy" to Cell(2, 2), "Voice" to Cell(3, 2),
            "Tiriac Collecti..." to Cell(0, 3), "Harris Teeter" to Cell(1, 3), "Vista Auction" to Cell(2, 3), "Moonlight" to Cell(3, 3),
            "DroidDeck" to Cell(0, 4), "Target" to Cell(1, 4), "WireGuard" to Cell(2, 4),
        ),
    )

    /** Text on the contacts widget of page 3; it sits almost on the grid, like labels do. */
    val contactNames = listOf("Ana", "Ben", "Cara", "Dan")

    private fun labels(page: Int) = expected[page].map { (text, cell) -> label(text, cell.col, cell.row) }

    val pages: List<List<OcrLine>> = listOf(
        listOf(
            statusBar,
            line("Sat, Nov 28 40°F", 89f, 317f, 51f),
            line("Today 62°F / 40°F · Clear night", 89f, 407f, 40f),
            line("Sat, Nov 28", 256f, 643f, 32f),
            line("07", 230f, 700f, 160f),
            line("22", 230f, 880f, 160f),
            line("Mon 6:30 AM", 264f, 1081f, 33f),
            line("Springfield", 823f, 660f, 44f),
            line("2:22", 775f, 760f, 140f),
            line("PM / Saturday", 809f, 971f, 40f),
            line("39°F", 776f, 1054f, 39f),
            line("43° / 32°", 1054f, 1056f, 34f),
            line("tv", 1027f, 1366f, 22f),
        ) + labels(0),
        listOf(statusBar, line("MTA", 470f, 1005f, 38f)) + labels(1),
        listOf(
            statusBar,
            line("$1,234.56", 84f, 280f, 60f),
            line("+$12.34 (2.31%)", 84f, 374f, 33f),
            line("Cryptocurrencies", 84f, 476f, 50f),
            line("BTC +1.05$61,62", 84f, 600f, 46f),
            line("Stocks", 84f, 723f, 48f),
            line("Fastest free server", 784f, 503f, 44f),
            line("Connect", 853f, 660f, 43f),
        ) + contactNames.mapIndexed { i, name ->
            val cx = listOf(214f, 497f, 781f, 1066f)[i]
            line(name, cx - name.length * 15f, 1111f, 33f, 30f)
        } + labels(2),
        listOf(statusBar, line("POLICE", 100f, 975f, 35f), line("DUO", 740f, 655f, 45f)) + labels(3),
    )

    // ------------------------------------------------------------------ a screen recording (860×1918)

    const val VIDEO_WIDTH = 860
    const val VIDEO_HEIGHT = 1918
    private const val VIDEO_SCALE = 860f / 1280f

    private fun scaled(l: OcrLine): OcrLine {
        fun b(x: Box) = Box(x.left * VIDEO_SCALE, x.top * VIDEO_SCALE, x.right * VIDEO_SCALE, x.bottom * VIDEO_SCALE)
        return OcrLine(l.text, b(l.box), l.words.map { TextLine(it.text, b(it.box)) })
    }

    /** Home screen pages 1 and 2 as frames of the recording. */
    val videoHome: List<List<OcrLine>> = listOf(pages[0].map(::scaled), pages[1].map(::scaled))

    private fun videoLabel(text: String, cx: Float, cy: Float, h: Float = 30f): OcrLine {
        val w = text.length * h * 0.5f
        return line(text, cx - w / 2f, cy - h / 2f, h, h * 0.5f)
    }

    val entertainmentApps = listOf("Plex", "Netflix", "Jellyfin", "Apple TV", "HBO Max", "Moonfin", "Prime Video", "Paramount+", "VOYO Rom...")

    /** Page 1 with the Entertainment folder open over it: it hides the labels it covers. */
    val videoEntertainmentOpen: List<OcrLine> = run {
        val hidden = setOf("Sound & vibr...", "Claude", "Entertainment", "Lowe's", "DOOR", "Music", "PM / Saturday", "2:22", "39°F", "43° / 32°", "07", "22", "Mon 6:30 AM", "tv")
        val background = videoHome[0].filterNot { it.text in hidden }
        val panel = entertainmentApps.mapIndexed { i, name ->
            videoLabel(name, listOf(315f, 510f, 707f)[i % 3], listOf(739f, 963f, 1188f)[i / 3])
        } + line("HBO max", 470f, 835f, 50f) + line("Entertainment", 243f, 1249f, 32f, 16f)
        background + panel
    }

    /** Page 2 with its unnamed folder open (top right): two apps and the "Edit Name" title. */
    val videoUnnamedOpen: List<OcrLine> = run {
        val hidden = setOf("Teamup", "Okta Verify", "Citizen")
        videoHome[1].filterNot { it.text in hidden } +
            listOf(videoLabel("Termius", 514f, 488f), videoLabel("aRDP Free", 707f, 488f), videoLabel("Edit Name", 611f, 566f, 32f))
    }
}
