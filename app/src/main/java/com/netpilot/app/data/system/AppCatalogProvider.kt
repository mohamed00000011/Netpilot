package com.netpilot.app.data.system

import android.Manifest
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.netpilot.app.domain.engine.AppCategoryMapper
import com.netpilot.app.domain.model.AppCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Real installed-app catalog with in-memory label/icon/category caches and
 * secondary Work/Clone profile support (docs/02-requirements.md MON-13, MON-14).
 * Only apps holding android.permission.INTERNET are listed (docs/06-ui-screens.md).
 */
class AppCatalogProvider(private val context: Context) {

    data class AppIdentity(
        val key: String,
        val label: String,
        val isSystemApp: Boolean,
        val isDeleted: Boolean,
        val isCloned: Boolean = false,
        val category: AppCategory = AppCategory.OTHER,
    )

    data class InstalledApp(
        val packageName: String,
        val label: String,
        val isSystemApp: Boolean,
        val uid: Int,
        val category: AppCategory = AppCategory.OTHER,
    )

    private data class CloneAppEntry(
        val key: String,
        val packageName: String,
        val label: String,
        val isSystemApp: Boolean,
        val category: AppCategory,
        val uid: Int,
        val profile: UserHandle,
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
    private val internetCache = HashMap<String, Boolean>()
    private val uidCache = HashMap<String, Int>()
    private val categoryCache = HashMap<String, AppCategory>()
    private val cloneByUid = HashMap<Int, CloneAppEntry>()
    private val cloneByKey = HashMap<String, CloneAppEntry>()
    private val iconCache = LruCache<String, ImageBitmap>(MAX_ICON_CACHE_ENTRIES)

    fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            labelCache.clear()
            systemCache.clear()
            internetCache.clear()
            uidCache.clear()
            categoryCache.clear()
            cloneByUid.clear()
            cloneByKey.clear()

            val apps = packageManager.getInstalledApplications(0)
            for (app in apps) {
                val label = try {
                    packageManager.getApplicationLabel(app).toString()
                } catch (_: RuntimeException) {
                    app.packageName
                }
                labelCache[app.packageName] = label
                systemCache[app.packageName] = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                internetCache[app.packageName] = packageManager.checkPermission(
                    Manifest.permission.INTERNET,
                    app.packageName,
                ) == PackageManager.PERMISSION_GRANTED
                uidCache[app.packageName] = app.uid
                @Suppress("DEPRECATION")
                val isGameFlag = (app.flags and ApplicationInfo.FLAG_IS_GAME) != 0
                categoryCache[app.packageName] = AppCategoryMapper.fromAndroidCategory(
                    androidCategory = app.category,
                    isGameFlag = isGameFlag,
                )
            }

            loadClonedProfilesLocked()
            loaded = true
        }
    }

    private fun loadClonedProfilesLocked() {
        val userManager = context.getSystemService(UserManager::class.java) ?: return
        val launcherApps = context.getSystemService(LauncherApps::class.java) ?: return
        val myUser = Process.myUserHandle()
        val profiles = try {
            userManager.userProfiles
        } catch (_: RuntimeException) {
            emptyList()
        }
        for (profile in profiles) {
            if (profile == myUser) continue
            val activities = try {
                launcherApps.getActivityList(null, profile)
            } catch (_: RuntimeException) {
                emptyList()
            }
            for (activity in activities) {
                val appInfo = activity.applicationInfo ?: continue
                val pkg = appInfo.packageName ?: continue
                val uid = appInfo.uid
                if (cloneByUid.containsKey(uid)) continue
                val label = activity.label?.toString()?.ifBlank { pkg } ?: pkg
                val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                @Suppress("DEPRECATION")
                val isGameFlag = (appInfo.flags and ApplicationInfo.FLAG_IS_GAME) != 0
                val category = AppCategoryMapper.fromAndroidCategory(
                    androidCategory = appInfo.category,
                    isGameFlag = isGameFlag,
                )
                val cloneKey = "$CLONE_KEY_PREFIX$uid:$pkg"
                val entry = CloneAppEntry(
                    key = cloneKey,
                    packageName = pkg,
                    label = label,
                    isSystemApp = isSystem,
                    category = category,
                    uid = uid,
                    profile = profile,
                )
                cloneByUid[uid] = entry
                cloneByKey[cloneKey] = entry
            }
        }
    }

    /** Clears caches after package add/remove so the next read is fresh. */
    fun invalidate() {
        synchronized(lock) {
            loaded = false
            labelCache.clear()
            systemCache.clear()
            internetCache.clear()
            uidCache.clear()
            categoryCache.clear()
            cloneByUid.clear()
            cloneByKey.clear()
            iconCache.evictAll()
        }
        _catalogVersion.value = _catalogVersion.value + 1L
    }

    /** Only apps holding android.permission.INTERNET are listed (docs/06-ui-screens.md). */
    fun installedApps(): List<InstalledApp> {
        ensureLoaded()
        return synchronized(lock) {
            val regular = labelCache.mapNotNull { (pkg, label) ->
                if (internetCache[pkg] != true) return@mapNotNull null
                InstalledApp(
                    packageName = pkg,
                    label = label,
                    isSystemApp = systemCache[pkg] == true,
                    uid = uidCache[pkg] ?: 0,
                    category = categoryCache[pkg] ?: AppCategory.OTHER,
                )
            }
            val clones = cloneByKey.values.mapNotNull { entry ->
                if (internetCache[entry.packageName] == false) return@mapNotNull null
                InstalledApp(
                    packageName = entry.key,
                    label = entry.label,
                    isSystemApp = entry.isSystemApp,
                    uid = entry.uid,
                    category = entry.category,
                )
            }
            (regular + clones).sortedBy { it.label.lowercase() }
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
            @Suppress("DEPRECATION")
            val isGameFlag = (app.flags and ApplicationInfo.FLAG_IS_GAME) != 0
            InstalledApp(
                packageName = packageName,
                label = label,
                isSystemApp = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                uid = app.uid,
                category = AppCategoryMapper.fromAndroidCategory(
                    androidCategory = app.category,
                    isGameFlag = isGameFlag,
                ),
            )
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    /** Resolves package keys for a UID, mapping secondary-user UIDs to `clone:<uid>:<pkg>`. */
    fun packagesForUid(uid: Int): List<String> {
        if (uid <= 0 || uid == SYSTEM_UID) return emptyList()
        if (isCrossUserUid(uid)) {
            ensureLoaded()
            val clone = synchronized(lock) { cloneByUid[uid] }
            return if (clone != null) listOf(clone.key) else emptyList()
        }
        return try {
            packageManager.getPackagesForUid(uid)?.toList().orEmpty()
        } catch (_: RuntimeException) {
            emptyList()
        }
    }

    /** Stable storage key for usage stats of a UID. */
    fun keyForUid(uid: Int): String {
        if (uid <= 0 || uid == SYSTEM_UID) return "uid:$uid"
        if (isCrossUserUid(uid)) {
            ensureLoaded()
            val clone = synchronized(lock) { cloneByUid[uid] }
            if (clone != null) return clone.key
            return "uid:$uid"
        }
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
            return AppIdentity(
                key = key,
                label = label,
                isSystemApp = uid <= 0 || uid == SYSTEM_UID,
                isDeleted = key == KEY_REMOVED,
            )
        }
        if (key.startsWith(CLONE_KEY_PREFIX) || isCrossUserUid(uid)) {
            val clone = synchronized(lock) { cloneByKey[key] ?: cloneByUid[uid] }
            if (clone != null) {
                return AppIdentity(
                    key = key,
                    label = clone.label,
                    isSystemApp = clone.isSystemApp,
                    isDeleted = false,
                    isCloned = true,
                    category = clone.category,
                )
            }
            if (isCrossUserUid(uid)) {
                return AppIdentity(
                    key = key,
                    label = LABEL_CLONED_FALLBACK,
                    isSystemApp = false,
                    isDeleted = false,
                    isCloned = true,
                    category = AppCategory.OTHER,
                )
            }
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
        val cached = synchronized(lock) {
            labelCache[key]?.let { label ->
                Triple(label, systemCache[key] == true, categoryCache[key] ?: AppCategory.OTHER)
            }
        }
        if (cached != null) {
            return AppIdentity(
                key = key,
                label = cached.first,
                isSystemApp = cached.second,
                isDeleted = false,
                isCloned = false,
                category = cached.third,
            )
        }
        return AppIdentity(key = key, label = "تطبيق محذوف", isSystemApp = false, isDeleted = true)
    }

    suspend fun loadIcon(key: String): ImageBitmap? {
        specialLabelFor(key)?.let { return null }
        if (key.startsWith("uid:")) return null
        ensureLoaded()
        synchronized(lock) {
            iconCache.get(key)?.let { return it }
        }
        val cloneEntry = if (key.startsWith(CLONE_KEY_PREFIX)) {
            synchronized(lock) { cloneByKey[key] }
        } else {
            null
        }
        val bitmap = withContext(Dispatchers.IO) {
            try {
                val drawable: Drawable = if (cloneEntry != null) {
                    val launcherApps = context.getSystemService(LauncherApps::class.java)
                    launcherApps
                        ?.getActivityList(cloneEntry.packageName, cloneEntry.profile)
                        ?.firstOrNull()
                        ?.getBadgedIcon(context.resources.displayMetrics.densityDpi)
                        ?: return@withContext null
                } else {
                    packageManager.getApplicationIcon(key)
                }
                val sizePx = ICON_SIZE_PX
                val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                drawable.setBounds(0, 0, sizePx, sizePx)
                drawable.draw(canvas)
                bmp.asImageBitmap()
            } catch (_: PackageManager.NameNotFoundException) {
                // The app was uninstalled between listing and icon load.
                null
            } catch (_: RuntimeException) {
                null
            }
        }
        if (bitmap != null) {
            synchronized(lock) { iconCache.put(key, bitmap) }
        }
        return bitmap
    }

    private fun isCrossUserUid(uid: Int): Boolean {
        if (uid < 0) return false
        val myUserId = Process.myUid() / PER_USER_UID_RANGE
        val targetUserId = uid / PER_USER_UID_RANGE
        return targetUserId != myUserId
    }

    private fun specialLabelFor(key: String): String? = when (key) {
        KEY_TETHERING -> "نقطة الاتصال (Hotspot)"
        KEY_REMOVED -> "تطبيقات محذوفة"
        KEY_ROOT -> "نواة النظام"
        KEY_SYSTEM -> "خدمات النظام الأساسية"
        KEY_ALL -> "إجمالي الاستهلاك"
        else -> null
    }

    companion object {
        const val UID_ALL = -1
        const val KEY_ALL = "uid:-1"
        const val KEY_TETHERING = "uid:-5"
        const val KEY_REMOVED = "uid:-4"
        const val KEY_ROOT = "uid:0"
        const val KEY_SYSTEM = "uid:1000"
        private const val SYSTEM_UID = 1000
        private const val PER_USER_UID_RANGE = 100_000
        const val CLONE_KEY_PREFIX = "clone:"
        private const val LABEL_CLONED_FALLBACK = "تطبيق مستنسخ / ملف ثانوي"
        private const val ICON_SIZE_PX = 96
        private const val MAX_ICON_CACHE_ENTRIES = 128
    }
}
