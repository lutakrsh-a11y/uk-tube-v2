package com.uk.tube.v2

import android.app.Application
import com.uk.tube.v2.core.OkHttpProvider
import com.uk.tube.v2.core.RustCore
import com.uk.tube.v2.core.UkPlayerEngine
import org.schabi.newpipe.extractor.NewPipe
import java.io.File

class UkTubeApp : Application() {
    override fun onCreate() {
        super.onCreate()

        // 1. Initialize shared strict fail-closed Rust core
        val stateDir = File(filesDir, "uktube_state").apply { mkdirs() }
        RustCore.nativeInit(stateDir.absolutePath)

        // 2. Initialize NewPipeExtractor with pooled HTTP/2 OkHttpClient (zero WebView!)
        NewPipe.init(OkHttpProvider.newPipeDownloader)

        // 3. Pre-warm DNS/TLS connection to YouTube for instant first tap
        OkHttpProvider.prewarm()

        // 4. Pre-warm ExoPlayer + 200 MB SimpleCache
        UkPlayerEngine.init(this)
    }
}
