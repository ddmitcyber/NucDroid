package com.nucdroid.app.nuclei

import android.content.Context
import java.io.File

/**
 * Satu-satunya sumber path yang dipakai semua proses Nuclei.
 *
 * Nuclei menyimpan template di $HOME/nuclei-templates dan konfigurasi di
 * $XDG_CONFIG_HOME/nuclei. Karena itu HOME diarahkan ke filesDir/home agar
 * template, config, dan cache berada di penyimpanan internal aplikasi.
 */
object NucleiPaths {

    fun homeDir(context: Context): File = File(context.filesDir, "home")

    fun configDir(context: Context): File = File(homeDir(context), ".config")

    fun cacheDir(context: Context): File = File(homeDir(context), ".cache")

    fun templatesDir(context: Context): File = File(homeDir(context), "nuclei-templates")

    fun tmpDir(context: Context): File = context.cacheDir

    fun caBundle(context: Context): File = File(context.filesDir, "cacert.pem")

    /** Membuat semua folder wajib sebelum binary Nuclei dijalankan. */
    fun ensure(context: Context): File {
        val home = homeDir(context)
        home.mkdirs()
        configDir(context).mkdirs()
        cacheDir(context).mkdirs()
        tmpDir(context).mkdirs()
        return home
    }

    /**
     * Versi lama aplikasi memakai filesDir/nuclei-templates (HOME = filesDir).
     * Jika folder lama berisi template dan folder baru belum ada, pindahkan
     * agar pengguna tidak perlu mengunduh ulang.
     */
    @Synchronized
    fun migrateLegacy(context: Context): Boolean {
        val legacy = File(context.filesDir, "nuclei-templates")
        if (!legacy.isDirectory) return false
        val target = templatesDir(context)
        val targetHasFiles = target.isDirectory && (target.listFiles()?.isNotEmpty() == true)
        if (targetHasFiles) return false
        return runCatching {
            target.parentFile?.mkdirs()
            if (target.exists()) target.deleteRecursively()
            if (legacy.renameTo(target)) {
                true
            } else {
                legacy.copyRecursively(target, overwrite = true)
                legacy.deleteRecursively()
                true
            }
        }.getOrDefault(false)
    }
}
