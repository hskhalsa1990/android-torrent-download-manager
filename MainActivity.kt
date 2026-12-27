package com.example.dm

import android.app.Activity
import android.app.DownloadManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.webkit.URLUtil
import android.widget.*
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentInfo
import java.io.File
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val session = SessionManager()
    private lateinit var status: TextView
    private val saveDir by lazy { File(getExternalFilesDir(null), "torrents").apply { mkdirs() } }

    private fun show(text: String) = runOnUiThread { status.text = text }

    private fun torrent(load: () -> ByteArray?) {
        show("टॉरेंट की जानकारी ली जा रही है…")
        thread {
            try {
                synchronized(session) { if (!session.isRunning) {
                    session.start()
                    session.applySettings(SettingsPack()
                        .connectionsLimit(500)
                        .downloadRateLimit(0)
                        .apply { setEnableDht(true) })
                } }
                val data = load() ?: return@thread show("जानकारी नहीं मिली")
                val info = TorrentInfo.bdecode(data)
                session.download(info, saveDir)
                while (!isDestroyed) {
                    val s = session.find(info.infoHash())?.status()
                    if (s != null) {
                        show("${info.name()}: ${(s.progress() * 100).toInt()}%\n⬇ ${s.downloadPayloadRate() / 1024} KB/s, seeds: ${s.numSeeds()}\nसेव: $saveDir")
                        if (s.isFinished) break
                    }
                    Thread.sleep(1000)
                }
            } catch (e: Exception) {
                show("गड़बड़ी: ${e.message}")
            }
        }
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (result == RESULT_OK) torrent { contentResolver.openInputStream(uri)?.use { it.readBytes() } }
    }

    override fun onDestroy() {
        super.onDestroy()
        thread { synchronized(session) { if (session.isRunning) session.stop() } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = EditText(this).apply { hint = "ਡਾਊਨਲੋਡ ਲਿੰਕ ਪੇਸਟ ਕਰੋ" }
        val start = Button(this).apply { text = "ਡਾਊਨਲੋਡ ਕਰੋ" }
        val list = Button(this).apply { text = "ਡਾਊਨਲੋਡ ਵੇਖੋ" }

        start.setOnClickListener {
            val link = url.text.toString().trim()
            if (link.startsWith("magnet:")) {
                torrent { session.fetchMagnet(link, 60, cacheDir) }
                return@setOnClickListener
            }
            if (!URLUtil.isNetworkUrl(link)) {
                url.error = "http ਜਾਂ https ਲਿੰਕ ਪਾਓ"
                return@setOnClickListener
            }
            val name = URLUtil.guessFileName(link, null, null)
            val request = DownloadManager.Request(Uri.parse(link))
                .setTitle(name)
                .setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            getSystemService(DownloadManager::class.java).enqueue(request)
            Toast.makeText(this, "ਡਾਊਨਲੋਡ ਸ਼ੁਰੂ ਹੋਇਆ", Toast.LENGTH_SHORT).show()
            url.text.clear()
        }
        list.setOnClickListener {
            startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
        }

        status = TextView(this)
        val pick = Button(this).apply { text = ".torrent फ़ाइल चुनें" }
        pick.setOnClickListener {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1)
        }

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setPadding(48, 48, 48, 48)
            addView(url); addView(start); addView(list); addView(pick); addView(status)
        })
    }
}
