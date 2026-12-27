package com.example.dm

import android.app.*
import android.content.*
import android.graphics.*
import android.net.Uri
import android.os.*
import android.text.*
import android.text.format.DateUtils
import android.view.*
import android.webkit.URLUtil
import android.widget.*
import org.libtorrent4j.*
import java.io.File
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val session = DownloadService.session
    private val ui = Handler(Looper.getMainLooper())
    private val items = LinkedHashMap<String, TorrentInfo>()
    private val ticks = mutableListOf<() -> Unit>()
    private val store by lazy { File(filesDir, "t").apply { mkdirs() } }
    private val saveDir by lazy {
        val public = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
        val dir = if (public) File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "DownloadManager")
            else File(getExternalFilesDir(null), "torrents")
        dir.apply { mkdirs() }
    }
    private val prefs by lazy { getSharedPreferences("s", MODE_PRIVATE) }
    private lateinit var body: LinearLayout
    private lateinit var search: EditText
    private lateinit var heading: TextView
    private lateinit var back: View
    private lateinit var fab: View
    private val pages = listOf("Details", "Status", "Files", "Trackers", "Peers", "Pieces")
    private val swipe by lazy {
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (open == null || e1 == null || Math.abs(e2.x - e1.x) < dp(100) || Math.abs(vx) < Math.abs(vy) * 2) return false
                val next = (tab + if (e2.x < e1.x) 1 else -1).coerceIn(0, pages.size - 1)
                if (next != tab) { tab = next; search.setText(""); render() }
                return false
            }
        })
    }
    override fun dispatchTouchEvent(e: MotionEvent): Boolean { swipe.onTouchEvent(e); return super.dispatchTouchEvent(e) }
    override fun onBackPressed() {
        if (open != null) { open = null; search.setText(""); render() } else super.onBackPressed()
    }
    private var filter = 0
    private var byProgress = false
    private var open: String? = null
    private var tab = 0
    private val levels = arrayOf("Skip", "Low", "Medium", "High", "Maximum")
    private val priorities = arrayOf(Priority.IGNORE, Priority.LOW, Priority.DEFAULT, Priority.SIX, Priority.TOP_PRIORITY)
    private fun level(hash: String, i: Int) = prefs.getInt("x$hash:$i", 2)
    private fun applyLimits() = session.applySettings(SettingsPack()
        .downloadRateLimit(prefs.getInt("down", 0) * 1024)
        .uploadRateLimit(prefs.getInt("up", 0) * 1024)
        .activeDownloads(prefs.getInt("queue", 3)))

    private val loop = object : Runnable {
        override fun run() { ticks.forEach { it() }; ui.postDelayed(this, 1000) }
    }

    override fun onCreate(b: Bundle?) {
        setTheme(if (prefs.getBoolean("dark", false)) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar)
        super.onCreate(b)
        search = EditText(this).apply { hint = "🔍 खोजें / ਖੋਜੋ"; setSingleLine() }
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = render()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        body = column()
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            back = icon(android.R.drawable.ic_media_previous, "ਵਾਪਸ") { onBackPressed() }
            addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
            heading = TextView(context).apply {
                textSize = 20f; setTextColor(fg); maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(12), 0, 0, 0) }
            addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
            actions = LinearLayout(context)
            addView(actions)
        }
        val main = column().apply {
            addView(header, LinearLayout.LayoutParams(-1, -2))
            addView(search.apply { setPadding(dp(16), dp(12), dp(16), dp(12)) })
            addView(ScrollView(this@MainActivity).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val add = TextView(this).apply {
            text = "+   Add torrent"; textSize = 15f; gravity = Gravity.CENTER; setTextColor(if (dark) Color.BLACK else Color.WHITE)
            setTypeface(null, Typeface.BOLD); setPadding(dp(20), 0, dp(22), 0)
            background = round(accent, 18); elevation = dp(6).toFloat()
            setOnClickListener { addDialog() }
        }
        fab = add
        setContentView(FrameLayout(this).apply {
            fitsSystemWindows = true
            addView(main, FrameLayout.LayoutParams(-1, -1))
            addView(add, FrameLayout.LayoutParams(-2, dp(56), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(20), dp(20)) })
        })
        thread {
            synchronized(session) { if (!session.isRunning) session.start() }
            session.applySettings(SettingsPack().connectionsLimit(500)
                .apply { setEnableDht(true) })
            applyLimits()
            store.listFiles()?.forEach { f -> runCatching { start(f.readBytes()) } }
            if (b == null) runOnUiThread { receive(intent) }
        }
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 2)
        startForegroundService(Intent(this, DownloadService::class.java))
        render()
        ui.post(loop)
    }

    private val dark get() = prefs.getBoolean("dark", false)
    private val accent get() = if (dark) Color.rgb(77, 208, 190) else Color.rgb(0, 105, 92)
    private val fg get() = if (dark) Color.WHITE else Color.rgb(32, 32, 32)
    private val soft get() = Color.argb(32, 128, 128, 128)
    private var searching = false
    private lateinit var actions: LinearLayout
    private fun round(c: Int, r: Int) = android.graphics.drawable.GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat() }
    private fun tint(c: Int) = android.content.res.ColorStateList.valueOf(c)
    private fun icon(res: Int, desc: String, f: (View) -> Unit) = ImageButton(this).apply {
        setImageResource(res); imageTintList = tint(fg); contentDescription = desc
        val v = android.util.TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, v, true)
        setBackgroundResource(v.resourceId); setOnClickListener { f(it) }
    }
    private fun line() = View(this).apply { setBackgroundColor(soft); layoutParams = LinearLayout.LayoutParams(-1, dp(1)) }
    private fun tabRow(names: List<String>, sel: Int, equal: Boolean, pick: (Int) -> Unit) = LinearLayout(this).apply {
        names.forEachIndexed { i, n -> addView(column().apply {
            addView(TextView(context).apply {
                text = n.uppercase(); textSize = 13f; gravity = Gravity.CENTER; setPadding(dp(16), dp(14), dp(16), dp(11))
                setTextColor(if (i == sel) accent else fg); setTypeface(null, Typeface.BOLD)
            }, LinearLayout.LayoutParams(-1, -2))
            addView(View(context).apply { setBackgroundColor(if (i == sel) accent else Color.TRANSPARENT) }, LinearLayout.LayoutParams(-1, dp(3)))
            setOnClickListener { pick(i) }
        }, LinearLayout.LayoutParams(if (equal) 0 else -2, -2, if (equal) 1f else 0f)) }
    }
    private fun menu(anchor: View) = PopupMenu(this, anchor).apply {
        val hash = open
        val names = if (hash == null) listOf("Resume all", "Pause all", "Settings")
            else listOf("Sequential download", "Move to Downloads", "Force reannounce", "Remove (keep files)")
        names.forEachIndexed { i, n -> menu.add(0, i, i, n) }
        setOnMenuItemClickListener { m ->
            if (hash == null) {
                if (m.itemId == 2) settings() else {
                    items.keys.filter { paused(it) == (m.itemId == 0) }.forEach { toggle(it) }
                }
            } else when (m.itemId) {
                0 -> {
                    val on = !prefs.getBoolean("q$hash", false)
                    handle(hash)?.let { if (on) it.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD) else it.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD) }
                    prefs.edit().putBoolean("q$hash", on).apply(); toast("Sequential: " + if (on) "ON" else "OFF")
                }
                1 -> if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) {
                    val to = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "DownloadManager").apply { mkdirs() }
                    handle(hash)?.let { it.moveStorage(to.path); prefs.edit().putString("d$hash", to.path).apply() }
                } else toast("ਪਹਿਲਾਂ Settings ਵਿੱਚ folder permission ਦਿਓ")
                2 -> handle(hash)?.forceReannounce()
                else -> {
                    handle(hash)?.let { session.remove(it) }
                    File(store, hash).delete(); items.remove(hash); open = null; render()
                }
            }
            true
        }
    }.show()
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun flat(t: String, f: () -> Unit) = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
        text = t; isAllCaps = false; setOnClickListener { f() } }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun button(t: String, f: () -> Unit) = Button(this).apply { text = t; isAllCaps = false; setOnClickListener { f() } }
        private fun label(t: CharSequence, size: Float = 14f) = TextView(this).apply { text = t; textSize = size; setPadding(0, 12, 0, 4) }
    private fun live(f: () -> CharSequence) = label(f()).also { v -> ticks.add { v.text = f() } }
    private fun bar(f: () -> Int) = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).also { v ->
        v.max = 100; v.progress = f(); ticks.add { v.progress = f() } }
    private fun tabs(names: List<String>, selected: Int, pick: (Int) -> Unit) = HorizontalScrollView(this).apply {
        addView(LinearLayout(context).apply {
            names.forEachIndexed { i, n -> addView(button(if (i == selected) "● $n" else n) { pick(i) }) }
        })
    }

    private fun handle(hash: String) = items[hash]?.let { session.find(it.infoHash()) }
    private fun paused(hash: String) = prefs.getBoolean("p$hash", false)

    private fun size(n: Long) = when {
        n >= 1L shl 30 -> "%.2f GB".format(n / 1073741824.0)
        n >= 1L shl 20 -> "%.1f MB".format(n / 1048576.0)
        else -> "${n / 1024} KB"
    }

    private fun state(hash: String) = if (paused(hash)) "Paused"
        else if (handle(hash)?.status()?.isFinished == true) "Seeding" else "Downloading"
    private fun eta(hash: String): String {
        val t = handle(hash)?.status() ?: return ""
        val rate = t.downloadPayloadRate().toLong(); val left = t.totalWanted() - t.totalDone()
        return if (rate > 0 && left > 0) " • ${DateUtils.formatElapsedTime(left / rate)}" else ""
    }
    private fun summary(hash: String): CharSequence {
        val t = handle(hash)?.status() ?: return "ਤਿਆਰ ਹੋ ਰਿਹਾ ਹੈ…"
        val up = t.isFinished
        val speed = size((if (up) t.uploadPayloadRate() else t.downloadPayloadRate()).toLong()) + "/s " + if (up) "↑" else "↓"
        val text = "${state(hash)} • ${percent(hash)}%${eta(hash)} • ${t.numSeeds()}/${t.numPeers()}\n${size(t.totalDone())}/${size(t.totalWanted())} • $speed"
        return SpannableString(text).apply {
            setSpan(android.text.style.StyleSpan(Typeface.BOLD), text.length - speed.length, text.length, 0) }
    }
    private fun percent(hash: String) = ((handle(hash)?.status()?.progress() ?: 0f) * 100).toInt()

    private fun toggle(hash: String) {
        val h = handle(hash) ?: return
        val pause = !paused(hash)
        h.unsetFlags(TorrentFlags.AUTO_MANAGED)
        if (pause) h.pause() else h.resume()
        prefs.edit().putBoolean("p$hash", pause).apply()
        render()
    }

    private fun render() {
        ticks.clear()
        body.removeAllViews()
        val hash = open
        search.visibility = if ((hash == null && searching) || (hash != null && tab == 2)) View.VISIBLE else View.GONE
        back.visibility = if (hash == null) View.GONE else View.VISIBLE
        fab.visibility = if (hash == null) View.VISIBLE else View.GONE
        heading.text = if (hash == null) "Download Manager" else items[hash]!!.name()
        actions.removeAllViews()
        fun act(res: Int, d: String, f: (View) -> Unit) = actions.addView(icon(res, d, f), LinearLayout.LayoutParams(dp(48), dp(48)))
        if (hash == null) {
            act(android.R.drawable.ic_menu_search, "Search") { searching = !searching; if (!searching) search.setText(""); render() }
            act(android.R.drawable.ic_menu_add, "Add link") { addDialog() }
            act(android.R.drawable.ic_menu_sort_by_size, "Sort") { byProgress = !byProgress; toast(if (byProgress) "Sort: progress" else "Sort: name"); render() }
        } else {
            act(if (paused(hash)) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause, "Pause or resume") { toggle(hash) }
            act(android.R.drawable.ic_popup_sync, "Recheck") { handle(hash)?.forceRecheck() }
        }
        act(android.R.drawable.ic_menu_more, "Menu") { menu(it) }
        if (hash == null) list() else details(hash)
    }

    private fun list() {
        body.addView(tabRow(listOf("All", "Queued", "Finished"), filter, true) { filter = it; render() })
        body.addView(line())
        val shown = items.keys.filter { h ->
            val done = handle(h)?.status()?.isFinished == true
            (filter == 0 || (filter == 2) == done) && items[h]!!.name().contains(search.text, true)
        }.sortedBy { if (byProgress) "%03d".format(100 - percent(it)) else items[it]!!.name() }
        if (shown.isEmpty()) body.addView(label("ਇੱਥੇ ਕੋਈ ਟੋਰੈਂਟ ਨਹੀਂ। ਹੇਠਾਂ + ਦਬਾ ਕੇ ਜੋੜੋ।").apply { setPadding(dp(16), dp(32), dp(16), 0) })
        shown.forEach { h ->
            val info = column().apply {
                setPadding(dp(16), dp(10), dp(4), dp(10))
                setOnClickListener { open = h; tab = 0; search.setText(""); render() }
                addView(label(items[h]!!.name(), 16f).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                addView(bar { percent(h) }.apply { progressTintList = android.content.res.ColorStateList.valueOf(accent) })
                addView(live { summary(h) }.apply { textSize = 12f })
            }
            val play = paused(h)
            val button = icon(if (play) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause, if (play) "Resume" else "Pause") { toggle(h) }
            button.background = round(if (play) accent else soft, 28)
            button.imageTintList = tint(if (play) Color.WHITE else accent)
            body.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), 0, 0, 0)
                addView(button, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            })
            body.addView(line())
        }
        body.addView(View(this), LinearLayout.LayoutParams(-1, dp(96)))
    }

    private fun details(hash: String) {
        val info = items[hash]!!
        val strip = tabRow(pages, tab, false) { tab = it; search.setText(""); render() }
        val scroller = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(strip) }
        body.addView(scroller)
        body.addView(line())
        scroller.post { strip.getChildAt(tab)?.let { scroller.scrollTo((it.left - dp(48)).coerceAtLeast(0), 0) } }
        fun stat(a: String, x: () -> String, b: String, y: () -> String) {
            body.addView(LinearLayout(this).apply {
                setPadding(dp(16), dp(10), dp(16), dp(10))
                listOf(a to x, b to y).forEachIndexed { i, p -> addView(column().apply {
                    gravity = if (i == 0) Gravity.START else Gravity.END
                    addView(label(p.first.uppercase(), 12f).apply { setTextColor(accent); setTypeface(null, Typeface.BOLD); gravity = if (i == 0) Gravity.START else Gravity.END })
                    addView(live { p.second() }.apply { gravity = if (i == 0) Gravity.START else Gravity.END })
                }, LinearLayout.LayoutParams(0, -2, 1f)) }
            })
            body.addView(line())
        }
        fun st() = handle(hash)?.status()
        when (tab) {
            0 -> body.addView(label("Size: ${size(info.totalSize())}\nFiles: ${info.numFiles()}\nHash: $hash\nSave: ${dirOf(hash)}").apply {
                setTextIsSelectable(true); setPadding(dp(16), dp(16), dp(16), 0) })
            1 -> {
                body.addView(column().apply {
                    background = round(soft, 16); setPadding(dp(16), dp(12), dp(16), dp(12))
                    addView(label(info.name(), 18f).apply { gravity = Gravity.CENTER; setTextColor(accent) })
                    addView(live { "${state(hash)}   ${"%.1f".format((st()?.progress() ?: 0f) * 100)}%" })
                    addView(bar { percent(hash) }.apply { progressTintList = tint(accent) })
                    addView(live { "${size((st()?.downloadPayloadRate() ?: 0).toLong())}/s ↓ • ${size((st()?.uploadPayloadRate() ?: 0).toLong())}/s ↑${eta(hash)}" })
                }, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(16), dp(16), dp(8)) })
                stat("Downloaded", { "${size(st()?.totalDone() ?: 0L)}/${size(st()?.totalWanted() ?: 0L)}" }, "Uploaded", { size(st()?.allTimeUpload() ?: 0L) })
                stat("Leechers", { "${st()?.let { it.numPeers() - it.numSeeds() } ?: 0}" }, "Seeders", { "${st()?.numSeeds() ?: 0}" })
                stat("Share ratio", { "%.2f".format((st()?.allTimeUpload() ?: 0L).toDouble() / (st()?.allTimeDownload() ?: 0L).coerceAtLeast(1)) },
                    "Pieces", { "${st()?.numPieces() ?: 0}/${info.numPieces()}" })
            }
            2 -> {
                val files = info.files()
                val shown = (0 until files.numFiles()).filter { files.fileName(it).contains(search.text, true) }
                fun choose(ids: List<Int>, p: Int) {
                    val h = handle(hash) ?: return
                    val e = prefs.edit()
                    ids.forEach { h.filePriority(it, priorities[p]); e.putInt("x$hash:$it", p) }
                    e.apply()
                    render()
                }
                fun ask(ids: List<Int>) {
                    AlertDialog.Builder(this).setTitle("Priority").setItems(levels) { _, p -> choose(ids, p) }.show()
                }
                body.addView(LinearLayout(this).apply {
                    addView(flat("Select all") { choose(shown, 2) }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(flat("Select none") { choose(shown, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(flat("Priority") { ask(shown) }, LinearLayout.LayoutParams(0, -2, 1f))
                })
                shown.forEach { i ->
                    fun done() = handle(hash)?.fileProgress()?.getOrNull(i) ?: 0L
                    val text = column().apply {
                        addView(label(files.fileName(i), 15f))
                        addView(bar { (done() * 100 / files.fileSize(i).coerceAtLeast(1)).toInt() }.apply { progressTintList = tint(accent) })
                        addView(live { "${size(done())}/${size(files.fileSize(i))} • ${levels[level(hash, i)]}" }.apply { textSize = 12f })
                        setOnClickListener {
                            AlertDialog.Builder(this@MainActivity).setItems(arrayOf("ਖੋਲ੍ਹੋ", "Stream", "Priority")) { _, w ->
                                if (w == 2) ask(listOf(i)) else openFile(hash, i, w == 1) }.show()
                        }
                    }
                    body.addView(LinearLayout(this).apply {
                        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(6), dp(8), dp(6))
                        addView(text, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(CheckBox(context).apply {
                            isChecked = level(hash, i) > 0; buttonTintList = tint(accent)
                            setOnClickListener { choose(listOf(i), if (isChecked) 2 else 0) }
                        })
                    })
                }
            }
            3 -> {
                body.addView(button("＋ Tracker ਜੋੜੋ") {
                    val e = EditText(this)
                    AlertDialog.Builder(this).setTitle("Tracker URL").setView(e).setPositiveButton("ਜੋੜੋ") { _, _ ->
                        handle(hash)?.addTracker(AnnounceEntry(e.text.toString().trim())); render() }.show()
                })
                handle(hash)?.trackers()?.forEach { body.addView(label(it.url())) }
            }
            4 -> {
                val list = column().apply { setPadding(dp(16), 0, dp(16), 0) }
                fun fill() {
                    list.removeAllViews()
                    val peers = handle(hash)?.peerInfo() ?: return
                    if (peers.isEmpty()) list.addView(label("ਅਜੇ ਕੋਈ peer ਨਹੀਂ"))
                    peers.take(50).forEach { p ->
                        list.addView(label("${p.client().ifEmpty { "Unknown" }}\n${size(p.downSpeed().toLong())}/s ↓ • ${size(p.upSpeed().toLong())}/s ↑"))
                        list.addView(line())
                    }
                }
                fill(); ticks.add { fill() }; body.addView(list)
            }
            5 -> {
                val n = info.numPieces()
                body.addView(live { "${handle(hash)?.status()?.numPieces() ?: 0}/$n pieces • ${size(info.pieceLength().toLong())}" })
                val map = PieceMap(this, n) { handle(hash)?.havePiece(it) == true }
                body.addView(map, LinearLayout.LayoutParams(-1, resources.displayMetrics.widthPixels))
                ticks.add { map.invalidate() }
            }
        }
    }

    private fun addDialog() {
        val input = EditText(this).apply { hint = "magnet ਜਾਂ http ਲਿੰਕ" }
        AlertDialog.Builder(this).setTitle("ਜੋੜੋ").setView(input)
            .setPositiveButton("ਡਾਊਨਲੋਡ") { _, _ -> addLink(input.text.toString().trim()) }
            .setNeutralButton(".torrent ਫਾਈਲ") { _, _ ->
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1)
            }
            .setNegativeButton("HTTP ਸੂਚੀ") { _, _ -> startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)) }
            .show()
    }

    private fun toast(t: String) = runOnUiThread { Toast.makeText(this, t, Toast.LENGTH_LONG).show() }

    private fun addLink(link: String) {
        if (link.startsWith("magnet:")) {
            toast("ਜਾਣਕਾਰੀ ਲਈ ਜਾ ਰਹੀ ਹੈ…")
            thread {
                runCatching { start(session.fetchMagnet(link, 60, cacheDir)!!, true) }
                    .onFailure { toast("Magnet ਨਹੀਂ ਖੁੱਲ੍ਹਿਆ") }
            }
        } else if (URLUtil.isNetworkUrl(link)) {
            val name = URLUtil.guessFileName(link, null, null)
            getSystemService(DownloadManager::class.java).enqueue(DownloadManager.Request(Uri.parse(link))
                .setAllowedOverMetered(!prefs.getBoolean("wifi", true))
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name))
        } else toast("ਗਲਤ ਲਿੰਕ")
    }

    private fun start(data: ByteArray, isNew: Boolean = false) {
        val info = TorrentInfo.bdecode(data)
        val hash = info.infoHash().toHex()
        File(store, hash).writeBytes(data)
        if (!prefs.contains("d$hash")) prefs.edit().putString("d$hash", saveDir.path).apply()
        session.download(info, dirOf(hash))
        var h = session.find(info.infoHash())
        var tries = 0
        while (h == null && tries++ < 50) { Thread.sleep(100); h = session.find(info.infoHash()) }
        (0 until info.numFiles()).forEach { h?.filePriority(it, priorities[level(hash, it)]) }
        if (prefs.getBoolean("q$hash", false)) h?.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
        if (paused(hash)) h?.let { it.unsetFlags(TorrentFlags.AUTO_MANAGED); it.pause() }
        runOnUiThread { items[hash] = info; if (isNew) { open = hash; tab = 2 }; render() }
    }

    private fun openFile(uri: Uri) = thread {
        runCatching { start(contentResolver.openInputStream(uri)!!.use { it.readBytes() }, true) }
            .onFailure { toast("ਇਹ .torrent ਫਾਈਲ ਨਹੀਂ ਖੁੱਲ੍ਹੀ") }
    }

    private fun receive(i: Intent) {
        val uri = i.data ?: return
        if (uri.scheme == "magnet") addLink(uri.toString()) else openFile(uri)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        data?.data?.let { openFile(it) }
    }

    private fun settings() {
        fun onOff(k: String, d: Boolean) = if (prefs.getBoolean(k, d)) "ON" else "OFF"
        val names = arrayOf("Wi-Fi only: ${onOff("wifi", true)}", "ਪੂਰਾ ਹੋਣ 'ਤੇ seeding ਬੰਦ: ${onOff("noseed", false)}",
            "ਸਪੀਡ ਸੀਮਾ", "ਇੱਕ ਸਮੇਂ ਡਾਊਨਲੋਡ (queue)", "Downloads ਫੋਲਡਰ ਵਿੱਚ ਸੇਵ ਕਰੋ", "Dark mode: ${onOff("dark", false)}", "Schedule (ਸਮਾਂ)")
        AlertDialog.Builder(this).setTitle("Settings").setItems(names) { _, w ->
            when (w) {
                0 -> prefs.edit().putBoolean("wifi", !prefs.getBoolean("wifi", true)).apply()
                1 -> prefs.edit().putBoolean("noseed", !prefs.getBoolean("noseed", false)).apply()
                2 -> limits()
                3 -> AlertDialog.Builder(this).setItems(arrayOf("1", "3", "5", "10")) { _, i ->
                    prefs.edit().putInt("queue", intArrayOf(1, 3, 5, 10)[i]).apply(); thread { applyLimits() } }.show()
                5 -> { prefs.edit().putBoolean("dark", !prefs.getBoolean("dark", false)).apply(); recreate() }
                6 -> schedule()
                else -> if (Build.VERSION.SDK_INT >= 30) {
                    startActivity(Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:$packageName")))
                    toast("Permission ਦੇ ਕੇ ਐਪ ਨੂੰ ਬੰਦ ਕਰਕੇ ਦੁਬਾਰਾ ਖੋਲ੍ਹੋ")
                } else toast("Android 11+ ਚਾਹੀਦਾ ਹੈ")
            }
        }.show()
    }

    private fun schedule() {
        fun field(k: String, d: Int) = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; setText("${prefs.getInt(k, d)}") }
        val from = field("from", 0)
        val to = field("to", 0)
        AlertDialog.Builder(this).setTitle("ਕਿੰਨੇ ਵਜੇ ਤੋਂ ਕਿੰਨੇ ਵਜੇ (0-23). ਦੋਵੇਂ ਇੱਕੋ = ਹਰ ਵੇਲੇ")
            .setView(column().apply { addView(from); addView(to) })
            .setPositiveButton("ਸੇਵ") { _, _ ->
                prefs.edit().putInt("from", (from.text.toString().toIntOrNull() ?: 0).coerceIn(0, 23))
                    .putInt("to", (to.text.toString().toIntOrNull() ?: 0).coerceIn(0, 23)).apply()
            }.show()
    }

    private fun dirOf(hash: String) = File(prefs.getString("d$hash", null) ?: saveDir.path)

    private fun openFile(hash: String, i: Int, stream: Boolean) {
        val info = items[hash]!!
        val file = File(dirOf(hash), info.files().filePath(i))
        val done = handle(hash)?.fileProgress()?.getOrNull(i) ?: 0L
        val complete = done >= info.files().fileSize(i)
        if (stream && !complete) {
            handle(hash)?.let { it.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD); it.filePriority(i, Priority.TOP_PRIORITY) }
            prefs.edit().putBoolean("q$hash", true).putInt("x$hash:$i", 4).apply()
        }
        if (!file.exists() || (!complete && (!stream || done < 10L * 1048576))) {
            toast(if (stream) "ਥੋੜ੍ਹਾ ਹੋਰ ਡਾਊਨਲੋਡ ਹੋਣ ਦਿਓ" else "ਫਾਈਲ ਅਜੇ ਪੂਰੀ ਨਹੀਂ")
            return
        }
        val uri = Uri.Builder().scheme("content").authority("com.example.dm.files").path(file.absolutePath).build()
        val type = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: ActivityNotFoundException) { toast("ਖੋਲ੍ਹਣ ਵਾਲੀ ਐਪ ਨਹੀਂ ਮਿਲੀ") }
    }

    private fun limits() {
        fun field(h: String, k: String) = EditText(this).apply {
            hint = h; inputType = InputType.TYPE_CLASS_NUMBER; setText("${prefs.getInt(k, 0)}") }
        val down = field("Download KB/s", "down")
        val up = field("Upload KB/s", "up")
        AlertDialog.Builder(this).setTitle("KB/s (0 = ਬੇਅੰਤ): ⬇ ਅਤੇ ⬆")
            .setView(column().apply { addView(down); addView(up) })
            .setPositiveButton("ਸੇਵ") { _, _ ->
                prefs.edit().putInt("down", down.text.toString().toIntOrNull() ?: 0)
                    .putInt("up", up.text.toString().toIntOrNull() ?: 0).apply()
                thread { applyLimits() }
            }.show()
    }

    override fun onDestroy() {
        super.onDestroy()
        ui.removeCallbacks(loop)
    }
}

class PieceMap(c: Context, private val n: Int, private val have: (Int) -> Boolean) : View(c) {
    private val paint = Paint()
    override fun onDraw(canvas: Canvas) {
        val cells = minOf(n, 600)
        val side = width / 25f
        for (i in 0 until cells) {
            val done = (i * n / cells until (i + 1) * n / cells).all(have)
            paint.color = if (done) Color.rgb(0, 150, 199) else Color.argb(50, 128, 128, 128)
            val x = i % 25 * side
            val y = i / 25 * side
            canvas.drawRect(x, y, x + side - 3, y + side - 3, paint)
        }
    }
}

class DownloadService : Service() {
    companion object { val session = SessionManager() }
    private val ui = Handler(Looper.getMainLooper())
    private var wake: PowerManager.WakeLock? = null
    private var wifi: android.net.wifi.WifiManager.WifiLock? = null

    private val infos = HashMap<String, TorrentInfo>()

    private fun check() {
        if (!session.isRunning) return
        val prefs = getSharedPreferences("s", MODE_PRIVATE)
        val metered = getSystemService(android.net.ConnectivityManager::class.java).isActiveNetworkMetered
        val from = prefs.getInt("from", 0)
        val to = prefs.getInt("to", 0)
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val inTime = from == to || if (from < to) hour in from until to else hour >= from || hour < to
        if (!inTime || (prefs.getBoolean("wifi", true) && metered)) session.pause() else session.resume()
        java.io.File(filesDir, "t").listFiles()?.forEach { f ->
            runCatching {
                val info = infos.getOrPut(f.name) { TorrentInfo.bdecode(f.readBytes()) }
                val h = session.find(info.infoHash()) ?: return@forEach
                if (!h.status().isFinished) return@forEach
                if (prefs.getBoolean("noseed", false)) { h.unsetFlags(TorrentFlags.AUTO_MANAGED); h.pause() }
                if (!prefs.getBoolean("n${f.name}", false)) {
                    prefs.edit().putBoolean("n${f.name}", true).apply()
                    getSystemService(NotificationManager::class.java).notify(f.name.hashCode(),
                        Notification.Builder(this, "d").setSmallIcon(android.R.drawable.stat_sys_download_done)
                            .setContentTitle("ਡਾਊਨਲੋਡ ਪੂਰਾ").setContentText(info.name()).build())
                }
            }
        }
    }

    private val loop = object : Runnable {
        override fun run() {
            check()
            getSystemService(NotificationManager::class.java).notify(1, note())
            ui.postDelayed(this, 2000)
        }
    }

    private fun note(): Notification {
        val openApp = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1,
            Intent(this, DownloadService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val down = if (session.isRunning) session.downloadRate() / 1024 else 0
        val up = if (session.isRunning) session.uploadRate() / 1024 else 0
        return Notification.Builder(this, "d")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Download Manager")
            .setContentText("⬇ $down KB/s  ⬆ $up KB/s")
            .setContentIntent(openApp)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "ਰੋਕੋ", stop).build())
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("d", "Downloads", NotificationManager.IMPORTANCE_LOW))
        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dm:download").apply { acquire(6 * 60 * 60 * 1000L) }
        wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager)
            .createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "dm:wifi").apply { acquire() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, note())
        if (intent?.action == "stop") halt() else { ui.removeCallbacks(loop); ui.post(loop) }
        return START_NOT_STICKY
    }

    private fun halt() {
        if (session.isRunning) session.pause()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) = halt()

    override fun onDestroy() {
        ui.removeCallbacks(loop)
        if (wake?.isHeld == true) wake?.release()
        if (wifi?.isHeld == true) wifi?.release()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

class FileShare : ContentProvider() {
    private fun file(uri: Uri): File {
        val f = File(uri.path!!).canonicalFile
        val roots = listOf(context!!.getExternalFilesDir(null)!!,
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "DownloadManager"))
        require(roots.any { f.path.startsWith(it.canonicalPath + "/") })
        return f
    }
    override fun onCreate() = true
    override fun openFile(uri: Uri, mode: String) = ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    override fun getType(uri: Uri) =
        android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file(uri).extension.lowercase())
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): android.database.Cursor {
        val f = file(uri)
        return android.database.MatrixCursor(arrayOf("_display_name", "_size")).apply { addRow(arrayOf<Any>(f.name, f.length())) }
    }
    override fun insert(uri: Uri, v: ContentValues?): Uri? = null
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
}
