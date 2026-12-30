package com.nucdroid.app

import android.app.Application
import android.content.Context
import com.nucdroid.app.ai.AiClient
import com.nucdroid.app.data.ScanDraft
import com.nucdroid.app.data.ScanRepository
import com.nucdroid.app.data.SettingsStore
import com.nucdroid.app.data.local.AppDatabase
import com.nucdroid.app.nuclei.NucleiManager
import com.nucdroid.app.nuclei.NucleiRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class NucDroidApp : Application() {
    lateinit var container: AppContainer
        private set
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // Isi cache daftar file template per subfolder saat aplikasi dibuka.
        appScope.launch { container.nucleiManager.warmTemplateCache() }
    }
}

class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    val database: AppDatabase = AppDatabase.get(appContext)
    val repository: ScanRepository = ScanRepository(database.scanDao())
    val settingsStore: SettingsStore = SettingsStore(appContext)
    val nucleiManager: NucleiManager = NucleiManager(appContext)
    val nucleiRunner: NucleiRunner = NucleiRunner(nucleiManager)
    val aiClient: AiClient = AiClient(settingsStore)
    val scanDraft = MutableStateFlow<ScanDraft?>(null)
    /** Permintaan dari History agar Results langsung terfilter ke sesi scan tertentu. */
    val resultsScanRequest = MutableStateFlow<Long?>(null)
}
