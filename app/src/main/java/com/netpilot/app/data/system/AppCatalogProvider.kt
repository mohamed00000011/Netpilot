package com.netpilot.app.data.system

import android.Manifest
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Real installed-app catalog with in-memory label/icon caches.
 * Only apps holding android.permission.INTERNET are listed (docs/06-ui-screens.md).
 * Special and shared UIDs map to plain Arabic display names.
 */
class AppCatalogProvider(private val context: Context) {

    data class AppIdentity(
        val key: String,
        val label: String,
        val isSystemApp: Boolean,
        val isDeleted: Boolean,
    )

    data class InstalledApp(
        val packageName: String,
        val label: String,
        val isSystemApp: Boolean,
        val uid: Int,
    )

    val selfPackageName: String get() = context.packageName
    private val packageManager: PackageManager = context.packageManager
    private val lock = Any()

    @Volatile
    private var loaded = false
    private val _catalogVersion = MutableStateFlow(0L)
    val catalogVersion: StateFlow<Long> = _catalogVersion.asStateFlow()
    private val labelCache = HashMap<String, String>()
    private val systemCache = HashMap<String, Boolean>()
    private val uidCache = HashMap<String, Int>()
    private val iconCache = HashMap<String, ImageBitmap?>()

    fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            labelCache.clear()
            systemCache.clear()
            uidCache.clear()
            val apps = packageManager.getInstalledApplications(0)
            for (app in apps) {
                if (packageManager.checkPermission(Manifest.permission.INTERNET, app.packageName) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    continue
                }
                val label = try {
                    packageManager.getApplicationLabel(app).toString()
                } catch (_: RuntimeException) {
                    app.packageName
                }
                labelCache[app.packageName] = label
                systemCache[app.packageName] = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                uidCache[app.packageName] = app.uid
            }
            loaded = true
        }
    }

    /** Clears caches after package add/remove so the next read is fresh. */
    fun invalidate() {
        synchronized(lock) {
            loaded = false
            labelCache.clear()
            systemCache.clear()
            uidCache.clear()
            iconCache.clear()
        }
        _catalogVersion.value = _catalogVersion.value + 1L
    }

    fun installedApps(): List<InstalledApp> {
        ensureLoaded()
        return synchronized(lock) {
            labelCache.map { (pkg, label) ->
                InstalledApp(
                    packageName = pkg,
                    label = label,
                    isSystemApp = systemCache[pkg] == true,
                    uid = uidCache[pkg] ?: 0,
                )
            }.sortedBy { it.label.lowercase() }
        }
    }

    /** Resolves a package even if it does not hold the INTERNET permission. */
    fun resolvePackageInfo(packageName: String): InstalledApp? {
        return try {
            val app = packageManager.getApplicationInfo(packageName, 0)
            val label = try {
                packageManager.getApplicationLabel(app).toString()
            } catch (_: RuntimeException) {
                packageName
            }
            InstalledApp(
                packageName = packageName,
                label = label,
                isSystemApp = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                uid = app.uid,
            )
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    /** Stable storage key for usage stats of a UID. */
    fun keyForUid(uid: Int): String {
        if (uid <= 0 || uid == SYSTEM_UID) return "uid:$uid"
        val packages = try {
            packageManager.getPackagesForUid(uid)
        } catch (_: RuntimeException) {
            null
        }
        if (packages.isNullOrEmpty() || packages.size > 1) return "uid:$uid"
        return packages[0]
    }

    fun isSharedOrSystemUid(uid: Int): Boolean {
        if (uid == SYSTEM_UID) return true
        val packages = try {
            packageManager.getPackagesForUid(uid)
        } catch (_: RuntimeException) {
            null
        }
        return !packages.isNullOrEmpty() && packages.size > 1
    }

    fun identityFor(key: String, uid: Int): AppIdentity {
        ensureLoaded()
        specialLabelFor(key)?.let { label ->
            return AppIdentity(key = key, label = label, isSystemApp = uid <= 0 || uid == SYSTEM_UID, isDeleted = key == KEY_REMOVED)
        }
        if (key.startsWith("uid:")) {
            val shared = isSharedOrSystemUid(uid)
            return AppIdentity(
                key = key,
                label = if (shared) "خدمات النظام الأساسية" else "تطبيق محذوف",
                isSystemApp = shared,
                isDeleted = !shared,
            )
        }
        val label = synchronized(lock) { labelCache[key] }
        if (label != null) {
            return AppIdentity(
                key = key,
                label = label,
                isSystemApp = systemCache[key] == true,
                isDeleted = false,
            )
        }
        return AppIdentity(key = key, label = "تطبيق محذوف", isSystemApp = false, isDeleted = true)
    }

    suspend fun loadIcon(key: String): ImageBitmap? {
        specialLabelFor(key)?.let { return null }
        if (key.startsWith("uid:")) return null
        synchronized(lock) {
            if (iconCache.containsKey(key)) return iconCache[key]
        }
        val bitmap = withContext(Dispatchers.IO) {
            try {
                val drawable = packageManager.getApplicationIcon(key)
                val sizePx = ICON_SIZE_PX
                val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                drawable.setBounds(0, 0, sizePx, sizePx)
                drawable.draw(canvas)
                bmp.asImageBitmap()
            } catch (_: RuntimeException) {
                null
            }
        }
        synchronized(lock) { iconCache[key] = bitmap }
        return bitmap
    }

    private fun specialLabelFor(key: String): String? = when (key) {
        KEY_TETHERING -> "نقطة الاتصال (Hotspot)"
        KEY_REMOVED -> "تطبيقات محذوفة"
        KEY_ROOT -> "نواة النظام"
        KEY_SYSTEM -> "خدمات النظام الأساسية"
        else -> null
    }

    companion object {
        const val KEY_TETHERING = "uid:-5"
        const val KEY_REMOVED = "uid:-4"
        const val KEY_ROOT = "uid:0"
        const val KEY_SYSTEM = "uid:1000"
        private const val SYSTEM_UID = 1000
        private const val ICON_SIZE_PX = 96
    }
}
