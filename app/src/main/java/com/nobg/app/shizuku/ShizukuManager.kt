package com.nobg.app.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import com.nobg.app.data.BackgroundPowerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import rikka.shizuku.Shizuku
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern
import kotlin.coroutines.resume
import com.nobg.app.shell.PrivilegedShell

object AppOps {
    const val RUN_IN_BACKGROUND = "RUN_IN_BACKGROUND"
    const val RUN_ANY_IN_BACKGROUND = "RUN_ANY_IN_BACKGROUND"
    const val POST_NOTIFICATION = "POST_NOTIFICATION"
    const val START_FOREGROUND = "START_FOREGROUND"
    const val WAKE_LOCK = "WAKE_LOCK"
    const val SCHEDULE_EXACT_ALARM = "SCHEDULE_EXACT_ALARM"
    const val USE_EXACT_ALARM = "USE_EXACT_ALARM"
    const val GET_INSTALLED_APPS = "GET_INSTALLED_APPS"
    const val GET_USAGE_STATS = "GET_USAGE_STATS"
    val ALL = listOf(RUN_IN_BACKGROUND, RUN_ANY_IN_BACKGROUND, POST_NOTIFICATION, START_FOREGROUND)
}

enum class ReadInstalledAppsMode(val opMode: String, val label: String) {
    ALLOW("allow", "Cho phép"),
    IGNORE("ignore", "Chặn an toàn (ignore)"),
    DENY("deny", "Chặn nghiêm ngặt (deny)")
}

data class AppBackgroundControlState(
    val blockRunInBg: Boolean = false,
    val blockWakeLock: Boolean = false,
    val blockAutoWake: Boolean = false,
    val isHibernated: Boolean = false,
    val isStandbyRestricted: Boolean = false,
    val readInstalledAppsMode: ReadInstalledAppsMode = ReadInstalledAppsMode.ALLOW,
    val readInstalledAppsUidSynced: Boolean = true,
    val readInstalledAppsSupported: Boolean = true,
    val usageStatsAllowed: Boolean = false
) {
    val allowReadInstalledApps: Boolean
        get() = readInstalledAppsMode == ReadInstalledAppsMode.ALLOW

    val isStrictLocked: Boolean
        get() = blockRunInBg && blockWakeLock && blockAutoWake && isStandbyRestricted
}

object ShizukuManager {

    private const val USER_SERVICE_TAG = "nobg-user-service"

    private var userService: IUserService? = null
    private var binding = false

    private val serviceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName("com.nobg.app", UserService::class.java.name))
            .daemon(false)
            .processNameSuffix("shizuku")
            .debuggable(false)
            .version(1)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            userService = if (binder != null && binder.pingBinder()) {
                IUserService.Stub.asInterface(binder)
            } else null
            if (userService != null) {
                PrivilegedShell.setShizukuBackend(userService!!)
            }
            binding = false
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            userService = null
            PrivilegedShell.clearShizukuBackend()
        }
    }

    fun isShizukuInstalled(): Boolean = try {
        Shizuku.pingBinder()
        true
    } catch (e: Throwable) {
        false
    }

    fun isShizukuRunning(): Boolean = try {
        Shizuku.pingBinder()
    } catch (e: Throwable) {
        false
    }

    fun hasPermission(): Boolean = try {
        Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
    } catch (e: Throwable) {
        false
    }

    fun requestPermission(requestCode: Int) {
        try {
            Shizuku.requestPermission(requestCode)
        } catch (_: Throwable) {
        }
    }

    fun bindUserService() {
        if (userService != null || binding || !Shizuku.pingBinder()) return
        binding = true
        try {
            Shizuku.bindUserService(serviceArgs, connection)
        } catch (e: Throwable) {
            binding = false
            e.printStackTrace()
        }
    }

    fun unbindUserService() {
        try {
            Shizuku.unbindUserService(serviceArgs, connection, true)
        } catch (_: Throwable) {
        }
        userService = null
    }

    fun isServiceBound(): Boolean = userService != null

    internal fun getService(): IUserService? = userService

    /**
     * Makes sure a privileged shell is actually usable before a package-management action.
     * Binding a Shizuku user service is asynchronous, so callers must not fire-and-forget the
     * bind and immediately execute a command.
     */
    suspend fun ensurePrivilegedBackend(timeoutMs: Long = 2_000L): Boolean {
        val shizukuAvailable = isShizukuRunning() && hasPermission()
        if (PrivilegedShell.isReady()) return true

        if (shizukuAvailable) {
            bindUserService()
            val attempts = (timeoutMs / 50L).coerceAtLeast(1L).toInt()
            repeat(attempts) {
                if (PrivilegedShell.isReady()) return true
                delay(50L)
            }
        }

        if (!PrivilegedShell.isReady()) {
            PrivilegedShell.tryConnectAdb()
        }
        return PrivilegedShell.isReady()
    }

    suspend fun exec(cmd: String): String = PrivilegedShell.exec(cmd)

    suspend fun forceStop(packageName: String): Boolean {
        if (!ensurePrivilegedBackend()) return false
        return !exec("am force-stop $packageName").isShellError()
    }

    suspend fun disablePackageResult(packageName: String): Pair<Boolean, String> {
        if (!ensurePrivilegedBackend()) {
            return false to "ERROR: no privileged backend connected"
        }
        val out = exec("pm disable-user --user 0 $packageName")
        val success = !out.isShellError() && isPackageDisabled(packageName)
        return Pair(success, out)
    }

    suspend fun disablePackage(packageName: String): Boolean {
        return disablePackageResult(packageName).first
    }

    suspend fun enablePackageResult(packageName: String): Pair<Boolean, String> {
        if (!ensurePrivilegedBackend()) {
            return false to "ERROR: no privileged backend connected"
        }
        val out = exec("pm enable $packageName")
        val success = !out.isShellError() && !isPackageDisabled(packageName)
        return success to out
    }

    suspend fun enablePackage(packageName: String): Boolean {
        return enablePackageResult(packageName).first
    }

    private fun String.isShellError(): Boolean = trimStart().startsWith("ERROR:", ignoreCase = true)

    suspend fun getApplicationEnabledState(packageName: String): Int {
        // 0 = COMPONENT_ENABLED_STATE_DEFAULT, 1 = ENABLED, 2 = DISABLED, 3 = DISABLED_USER
        val out = exec("pm list packages -d")
        return if (out.lineSequence().any { it.trim() == "package:$packageName" }) 3 else 0
    }

    suspend fun isPackageDisabled(packageName: String): Boolean {
        val out = exec("pm list packages -d")
        return out.lineSequence().any { it.trim() == "package:$packageName" }
    }

    suspend fun getDisabledPackages(): Set<String> {
        val resultSet = mutableSetOf<String>()
        try {
            val out = exec("pm list packages -d")
            out.lines().forEach { line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("package:")) {
                    resultSet.add(trimmed.substringAfter("package:").trim())
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return resultSet
    }

    suspend fun launchPackage(packageName: String) {
        exec("monkey -p $packageName -c android.intent.category.LAUNCHER 1")
    }

    suspend fun setAppOp(packageName: String, op: String, allow: Boolean) {
        val mode = if (allow) "allow" else "deny"
        exec("appops set $packageName $op $mode")
    }

    suspend fun getAppOp(packageName: String, op: String): String {
        val out = exec("appops get $packageName $op")
        return when {
            out.contains("allow", ignoreCase = true) -> "allow"
            out.contains("deny", ignoreCase = true) -> "deny"
            out.contains("ignore", ignoreCase = true) -> "ignore"
            else -> "default"
        }
    }

    suspend fun grantUsageStatsAccessToSelf(context: Context): Boolean {
        if (hasUsageStatsAccess(context)) return true
        if (!ensurePrivilegedBackend()) return false
        exec("appops set ${context.packageName} GET_USAGE_STATS allow")
        exec("appops set ${context.packageName} android:get_usage_stats allow")
        exec("pm grant ${context.packageName} android.permission.PACKAGE_USAGE_STATS")
        return hasUsageStatsAccess(context)
    }

    suspend fun hasUsageStatsAccess(context: Context): Boolean {
        try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? android.app.AppOpsManager
            if (appOps != null) {
                val mode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    appOps.unsafeCheckOpNoThrow(
                        android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                        android.os.Process.myUid(),
                        context.packageName
                    )
                } else {
                    @Suppress("DEPRECATION")
                    appOps.checkOpNoThrow(
                        android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                        android.os.Process.myUid(),
                        context.packageName
                    )
                }
                if (mode == android.app.AppOpsManager.MODE_ALLOWED) return true
            }
        } catch (_: Exception) {}

        val out = exec("appops get ${context.packageName} GET_USAGE_STATS")
        return out.contains("allow", ignoreCase = true)
    }

    suspend fun isUserPowerWhitelisted(packageName: String): Boolean {
        val output = exec("dumpsys deviceidle whitelist")
        val userSection = if (output.contains("User-whitelist:")) {
            output.substringAfter("User-whitelist:")
        } else output
        return userSection.contains("package:$packageName") || userSection.contains(",$packageName,") || userSection.contains(" $packageName")
    }

    suspend fun isSystemPowerWhitelisted(packageName: String): Boolean {
        val output = exec("dumpsys deviceidle whitelist")
        if (!output.contains("System-whitelist:")) return false
        val systemSection = output.substringAfter("System-whitelist:").substringBefore("User-whitelist:")
        return systemSection.contains("package:$packageName") || systemSection.contains(",$packageName,") || systemSection.contains(" $packageName")
    }

    suspend fun isPowerWhitelisted(packageName: String): Boolean {
        return isUserPowerWhitelisted(packageName)
    }

    suspend fun getStandbyBucket(packageName: String): String {
        return exec("am get-standby-bucket $packageName")
    }

    suspend fun getPowerMode(packageName: String): BackgroundPowerState {
        // Check UNRESTRICTED first — whitelist always takes priority
        if (isUserPowerWhitelisted(packageName)) {
            return BackgroundPowerState.UNRESTRICTED
        }

        val bucket = getStandbyBucket(packageName)
        val appOpState = getAppOp(packageName, AppOps.RUN_IN_BACKGROUND)

        if (bucket.contains("45") || bucket.contains("RESTRICTED", ignoreCase = true) || appOpState == "ignore" || appOpState == "deny") {
            return BackgroundPowerState.RESTRICTED
        }

        return BackgroundPowerState.OPTIMIZED
    }

    /**
     * Reliable bulk power state retrieval across all Android ROMs.
     * Uses parallel coroutines with direct system query per app for 100% accuracy.
     */
    suspend fun getAllAppPowerModes(packages: List<String>): Map<String, BackgroundPowerState> = coroutineScope {
        val resultMap = ConcurrentHashMap<String, BackgroundPowerState>()
        try {
            // 1. Device Idle Whitelist (fast, single command)
            val whitelistOut = exec("dumpsys deviceidle whitelist")
            val systemSection = if (whitelistOut.contains("System-whitelist:")) {
                whitelistOut.substringAfter("System-whitelist:").substringBefore("User-whitelist:")
            } else ""

            val userSection = if (whitelistOut.contains("User-whitelist:")) {
                whitelistOut.substringAfter("User-whitelist:")
            } else whitelistOut

            val systemWhitelistedSet = mutableSetOf<String>()
            val pkgPattern = Pattern.compile("(?:package:)?([a-zA-Z0-9._]+)")
            var matcher = pkgPattern.matcher(systemSection)
            while (matcher.find()) {
                val p = matcher.group(1)
                if (p != null) systemWhitelistedSet.add(p)
            }

            val userWhitelistedSet = mutableSetOf<String>()
            matcher = pkgPattern.matcher(userSection)
            while (matcher.find()) {
                val p = matcher.group(1)
                if (p != null && p !in systemWhitelistedSet) {
                    userWhitelistedSet.add(p)
                }
            }

            // 2. Query non-whitelisted packages using clean bulk shell execution (40 packages per shell process)
            val nonWhitelistedPkgs = packages.filter { !userWhitelistedSet.contains(it) }
            for (pkg in packages) {
                if (userWhitelistedSet.contains(pkg)) {
                    resultMap[pkg] = BackgroundPowerState.UNRESTRICTED
                }
            }

            val restrictedBucketSet = mutableSetOf<String>()
            val ignoredAppOpsSet = mutableSetOf<String>()

            // Bulk standby bucket query: 40 packages per shell command
            nonWhitelistedPkgs.chunked(40).forEach { chunk ->
                val cmds = chunk.joinToString("; ") { pkg -> "echo PKG:$pkg:\$(am get-standby-bucket $pkg 2>/dev/null)" }
                val out = exec(cmds)
                for (line in out.lines()) {
                    if (!line.startsWith("PKG:")) continue
                    val parts = line.removePrefix("PKG:").split(":")
                    if (parts.size >= 2) {
                        val pkg = parts[0]
                        val bucket = parts[1].trim()
                        if (bucket == "45" || bucket.contains("RESTRICTED", ignoreCase = true)) {
                            restrictedBucketSet.add(pkg)
                        }
                    }
                }
            }

            // Bulk appops query for remaining non-restricted packages
            val remainingPkgs = nonWhitelistedPkgs.filter { !restrictedBucketSet.contains(it) }
            remainingPkgs.chunked(40).forEach { chunk ->
                val cmds = chunk.joinToString("; ") { pkg -> "echo PKG:$pkg:\$(appops get $pkg RUN_IN_BACKGROUND 2>/dev/null)" }
                val out = exec(cmds)
                for (line in out.lines()) {
                    if (!line.startsWith("PKG:")) continue
                    val parts = line.removePrefix("PKG:").split(":", limit = 3)
                    if (parts.size >= 3) {
                        val pkg = parts[0]
                        val opResult = parts[1].trim() + ":" + parts[2]
                        if (opResult.contains("ignore", ignoreCase = true) || opResult.contains("deny", ignoreCase = true)) {
                            ignoredAppOpsSet.add(pkg)
                        }
                    }
                }
            }

            for (pkg in nonWhitelistedPkgs) {
                if (restrictedBucketSet.contains(pkg) || ignoredAppOpsSet.contains(pkg)) {
                    resultMap[pkg] = BackgroundPowerState.RESTRICTED
                } else {
                    resultMap[pkg] = BackgroundPowerState.OPTIMIZED
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            for (pkg in packages) {
                resultMap[pkg] = getPowerMode(pkg)
            }
        }
        return@coroutineScope resultMap
    }

    suspend fun setPowerMode(packageName: String, mode: BackgroundPowerState) {
        when (mode) {
            BackgroundPowerState.RESTRICTED -> {
                exec("am set-standby-bucket $packageName restricted")
                exec("dumpsys deviceidle whitelist -$packageName")
                exec("appops set $packageName ${AppOps.RUN_IN_BACKGROUND} ignore")
                exec("appops set $packageName ${AppOps.RUN_ANY_IN_BACKGROUND} ignore")
                exec("appops set $packageName ${AppOps.START_FOREGROUND} deny")
                exec("appops set $packageName ${AppOps.POST_NOTIFICATION} deny")
            }
            BackgroundPowerState.OPTIMIZED -> {
                exec("am set-standby-bucket $packageName working_set")
                exec("dumpsys deviceidle whitelist -$packageName")
                exec("appops set $packageName ${AppOps.RUN_IN_BACKGROUND} allow")
                exec("appops set $packageName ${AppOps.RUN_ANY_IN_BACKGROUND} allow")
                exec("appops set $packageName ${AppOps.START_FOREGROUND} allow")
                exec("appops set $packageName ${AppOps.POST_NOTIFICATION} allow")
            }
            BackgroundPowerState.UNRESTRICTED -> {
                exec("am set-standby-bucket $packageName active")
                exec("dumpsys deviceidle whitelist +$packageName")
                exec("appops set $packageName ${AppOps.RUN_IN_BACKGROUND} allow")
                exec("appops set $packageName ${AppOps.RUN_ANY_IN_BACKGROUND} allow")
                exec("appops set $packageName ${AppOps.START_FOREGROUND} allow")
                exec("appops set $packageName ${AppOps.POST_NOTIFICATION} allow")
            }
            BackgroundPowerState.UNKNOWN -> {}
        }
    }

    private fun parseAppOpMode(line: String): String? {
        val beforeMeta = line.substringBefore(';').trim()
        val token = beforeMeta.substringAfterLast(':').trim()
            .removePrefix("mode=")
            .trim()
            .substringBefore(' ')
            .lowercase()
        return when (token) {
            "allow", "ignore", "deny", "default", "foreground" -> token
            else -> null
        }
    }

    suspend fun getAppBackgroundControlState(packageName: String): AppBackgroundControlState {
        if (!ensurePrivilegedBackend()) return AppBackgroundControlState()
        val cmd = buildString {
            append("echo BG1:\$(appops get $packageName ${AppOps.RUN_IN_BACKGROUND} 2>/dev/null); ")
            append("echo BG2:\$(appops get $packageName ${AppOps.RUN_ANY_IN_BACKGROUND} 2>/dev/null); ")
            append("echo WL:\$(appops get $packageName ${AppOps.WAKE_LOCK} 2>/dev/null); ")
            append("echo FGS:\$(appops get $packageName ${AppOps.START_FOREGROUND} 2>/dev/null); ")
            append("echo ALM:\$(appops get $packageName ${AppOps.SCHEDULE_EXACT_ALARM} 2>/dev/null); ")
            append("echo HIB:\$(cmd app_hibernation get-state $packageName 2>/dev/null); ")
            append("echo BKT:\$(am get-standby-bucket $packageName 2>/dev/null); ")
            append("echo RAPP_START; cmd appops get $packageName ${AppOps.GET_INSTALLED_APPS} 2>&1; echo RAPP_END; ")
            append("echo USTATS_START; cmd appops get $packageName ${AppOps.GET_USAGE_STATS} 2>/dev/null; echo USTATS_END")
        }
        val out = exec(cmd)
        if (out.isShellError()) return AppBackgroundControlState()

        var bg1 = ""
        var bg2 = ""
        var wl = ""
        var fgs = ""
        var alm = ""
        var hib = ""
        var bkt = ""
        var rappSupported = true
        var rappUidMode: String? = null
        var rappPkgMode: String? = null
        var ustatsUidMode: String? = null
        var ustatsPkgMode: String? = null
        var section = 0 // 0 = header, 1 = RAPP, 2 = USTATS

        out.lineSequence().forEach { line ->
            val trimmed = line.trim()
            when {
                trimmed == "RAPP_START" -> section = 1
                trimmed == "RAPP_END" -> section = 0
                trimmed == "USTATS_START" -> section = 2
                trimmed == "USTATS_END" -> section = 0
                section == 1 -> {
                    when {
                        trimmed.contains("Unknown operation", ignoreCase = true) ||
                            trimmed.startsWith("Error: Unknown", ignoreCase = true) -> {
                            rappSupported = false
                        }
                        trimmed.startsWith("Uid mode:", ignoreCase = true) &&
                            trimmed.contains(AppOps.GET_INSTALLED_APPS, ignoreCase = true) -> {
                            rappUidMode = parseAppOpMode(trimmed)
                        }
                        trimmed.contains(AppOps.GET_INSTALLED_APPS, ignoreCase = true) -> {
                            rappPkgMode = parseAppOpMode(trimmed)
                        }
                    }
                }
                section == 2 -> {
                    when {
                        trimmed.startsWith("Uid mode:", ignoreCase = true) &&
                            trimmed.contains(AppOps.GET_USAGE_STATS, ignoreCase = true) -> {
                            ustatsUidMode = parseAppOpMode(trimmed)
                        }
                        trimmed.contains(AppOps.GET_USAGE_STATS, ignoreCase = true) -> {
                            ustatsPkgMode = parseAppOpMode(trimmed)
                        }
                    }
                }
                line.startsWith("BG1:") -> bg1 = line.removePrefix("BG1:")
                line.startsWith("BG2:") -> bg2 = line.removePrefix("BG2:")
                line.startsWith("WL:") -> wl = line.removePrefix("WL:")
                line.startsWith("FGS:") -> fgs = line.removePrefix("FGS:")
                line.startsWith("ALM:") -> alm = line.removePrefix("ALM:")
                line.startsWith("HIB:") -> hib = line.removePrefix("HIB:").trim()
                line.startsWith("BKT:") -> bkt = line.removePrefix("BKT:").trim()
            }
        }
        fun isBlocked(raw: String): Boolean =
            raw.contains("ignore", ignoreCase = true) || raw.contains("deny", ignoreCase = true)

        val readInstalledAppsMode = when {
            !rappSupported -> ReadInstalledAppsMode.ALLOW
            rappUidMode == "deny" || rappPkgMode == "deny" -> ReadInstalledAppsMode.DENY
            rappUidMode == "ignore" || rappPkgMode == "ignore" -> ReadInstalledAppsMode.IGNORE
            else -> ReadInstalledAppsMode.ALLOW
        }
        val readInstalledAppsUidSynced = when (readInstalledAppsMode) {
            ReadInstalledAppsMode.ALLOW -> true
            ReadInstalledAppsMode.IGNORE -> rappUidMode == "ignore"
            ReadInstalledAppsMode.DENY -> rappUidMode == "deny"
        }
        val usageStatsAllowed = when {
            ustatsUidMode == "ignore" || ustatsUidMode == "deny" -> false
            ustatsUidMode == "allow" -> true
            ustatsPkgMode == "allow" -> true
            else -> false
        }

        return AppBackgroundControlState(
            blockRunInBg = isBlocked(bg1) || isBlocked(bg2),
            blockWakeLock = isBlocked(wl),
            blockAutoWake = isBlocked(fgs) || isBlocked(alm),
            isHibernated = hib.equals("true", ignoreCase = true),
            isStandbyRestricted = bkt == "45" || bkt.contains("RESTRICTED", ignoreCase = true),
            readInstalledAppsMode = readInstalledAppsMode,
            readInstalledAppsUidSynced = readInstalledAppsUidSynced,
            readInstalledAppsSupported = rappSupported,
            usageStatsAllowed = usageStatsAllowed
        )
    }

    suspend fun setReadInstalledAppsMode(
        packageName: String,
        mode: ReadInstalledAppsMode,
        forceStopOnBlock: Boolean = true
    ) {
        if (!ensurePrivilegedBackend()) return
        val opMode = mode.opMode
        val isAllow = mode == ReadInstalledAppsMode.ALLOW
        val pmAction = if (isAllow) "grant" else "revoke"
        val isSelf = packageName == "com.nobg.app"

        val cmd = buildString {
            // 1. Update OEM runtime permission first (MIUI/HyperOS/ColorOS CN/OriginOS).
            // Note: android.permission.QUERY_ALL_PACKAGES is INSTALL_GRANTED (protectionLevel=normal)
            // and cannot be revoked via `pm revoke` without root/LSPosed.
            append("pm $pmAction $packageName com.android.permission.GET_INSTALLED_APPS 2>/dev/null; ")

            // 2. Apply AppOp GET_INSTALLED_APPS at BOTH UID level and Package level.
            // On ColorOS/OPlus (op 10001) and Android AppOpsService, package-only mode is insufficient without UID mode.
            append("cmd appops set --uid $packageName ${AppOps.GET_INSTALLED_APPS} $opMode 2>/dev/null || { ")
            append("UID_NUM=\$(cmd package list packages -U $packageName 2>/dev/null | grep -F \"package:$packageName uid:\" | cut -d: -f3 | cut -d, -f1 | head -n 1); ")
            append("[ -n \"\$UID_NUM\" ] && cmd appops set \"\$UID_NUM\" ${AppOps.GET_INSTALLED_APPS} $opMode 2>/dev/null; }; ")
            append("cmd appops set $packageName ${AppOps.GET_INSTALLED_APPS} $opMode 2>/dev/null; ")

            // 3. When blocking, revert GET_USAGE_STATS to default (system-denied for normal apps)
            // at both UID and Package levels so the app cannot inspect installed/running apps via UsageStatsManager.
            if (!isAllow && !isSelf) {
                append("cmd appops set --uid $packageName ${AppOps.GET_USAGE_STATS} default 2>/dev/null; ")
                append("cmd appops set $packageName ${AppOps.GET_USAGE_STATS} default 2>/dev/null; ")
            }

            // 4. Immediately flush pending AppOps changes to persistent storage (/data/system/appops.xml).
            append("cmd appops write-settings 2>/dev/null")

            // 5. Force-stop target app on block so cached app lists & process state are cleared immediately.
            if (!isAllow && forceStopOnBlock && !isSelf) {
                append("; am force-stop $packageName 2>/dev/null")
            }
        }
        exec(cmd)
    }

    suspend fun setAllowReadInstalledApps(packageName: String, allow: Boolean) {
        setReadInstalledAppsMode(
            packageName = packageName,
            mode = if (allow) ReadInstalledAppsMode.ALLOW else ReadInstalledAppsMode.IGNORE,
            forceStopOnBlock = !allow
        )
    }

    suspend fun getStrictLockedPackages(): Set<String> {
        if (!ensurePrivilegedBackend()) return emptySet()
        suspend fun queryBlocked(op: String): Set<String> {
            val out = exec("appops query-op $op ignore 2>/dev/null; appops query-op $op deny 2>/dev/null")
            return out.lineSequence()
                .map { it.trim() }
                .filter { it.isNotBlank() && it.contains('.') && !it.startsWith("Error") }
                .toSet()
        }
        val bgSet = queryBlocked(AppOps.RUN_IN_BACKGROUND) + queryBlocked(AppOps.RUN_ANY_IN_BACKGROUND)
        val wlSet = queryBlocked(AppOps.WAKE_LOCK)
        val fgsSet = queryBlocked(AppOps.START_FOREGROUND)
        return bgSet.intersect(wlSet).intersect(fgsSet)
    }

    suspend fun setBlockRunInBackground(packageName: String, block: Boolean) {
        if (!ensurePrivilegedBackend()) return
        val mode = if (block) "ignore" else "allow"
        exec(
            "appops set $packageName ${AppOps.RUN_IN_BACKGROUND} $mode; " +
                "appops set $packageName ${AppOps.RUN_ANY_IN_BACKGROUND} $mode"
        )
    }

    suspend fun setBlockWakeLock(packageName: String, block: Boolean) {
        if (!ensurePrivilegedBackend()) return
        val mode = if (block) "ignore" else "allow"
        exec("appops set $packageName ${AppOps.WAKE_LOCK} $mode")
    }

    suspend fun setBlockAutoWake(packageName: String, block: Boolean) {
        if (!ensurePrivilegedBackend()) return
        val fgsMode = if (block) "ignore" else "allow"
        val alarmMode = if (block) "deny" else "default"
        exec(
            "appops set $packageName ${AppOps.START_FOREGROUND} $fgsMode; " +
                "appops set $packageName ${AppOps.SCHEDULE_EXACT_ALARM} $alarmMode 2>/dev/null; " +
                "appops set $packageName ${AppOps.USE_EXACT_ALARM} $alarmMode 2>/dev/null; " +
                "appops set $packageName BOOT_COMPLETED $fgsMode 2>/dev/null"
        )
    }

    suspend fun setAppHibernation(packageName: String, hibernate: Boolean) {
        if (!ensurePrivilegedBackend()) return
        val flag = if (hibernate) "true" else "false"
        exec("cmd app_hibernation set-state $packageName $flag 2>/dev/null || cmd hibernation set-application-hibernation-state 0 $packageName $flag 2>/dev/null")
    }

    suspend fun setStrictBackgroundLock(packageName: String, lock: Boolean) {
        if (!ensurePrivilegedBackend()) return
        if (lock) {
            exec(
                "appops set $packageName ${AppOps.RUN_IN_BACKGROUND} ignore; " +
                    "appops set $packageName ${AppOps.RUN_ANY_IN_BACKGROUND} ignore; " +
                    "appops set $packageName ${AppOps.WAKE_LOCK} ignore; " +
                    "appops set $packageName ${AppOps.START_FOREGROUND} ignore; " +
                    "appops set $packageName ${AppOps.SCHEDULE_EXACT_ALARM} deny 2>/dev/null; " +
                    "appops set $packageName ${AppOps.USE_EXACT_ALARM} deny 2>/dev/null; " +
                    "appops set $packageName BOOT_COMPLETED ignore 2>/dev/null; " +
                    "am set-standby-bucket $packageName restricted; " +
                    "dumpsys deviceidle whitelist -$packageName; " +
                    "cmd app_hibernation set-state $packageName true 2>/dev/null; " +
                    "am force-stop $packageName"
            )
        } else {
            exec(
                "appops set $packageName ${AppOps.RUN_IN_BACKGROUND} allow; " +
                    "appops set $packageName ${AppOps.RUN_ANY_IN_BACKGROUND} allow; " +
                    "appops set $packageName ${AppOps.WAKE_LOCK} allow; " +
                    "appops set $packageName ${AppOps.START_FOREGROUND} allow; " +
                    "appops set $packageName ${AppOps.SCHEDULE_EXACT_ALARM} default 2>/dev/null; " +
                    "appops set $packageName ${AppOps.USE_EXACT_ALARM} default 2>/dev/null; " +
                    "appops set $packageName BOOT_COMPLETED allow 2>/dev/null; " +
                    "am set-standby-bucket $packageName working_set; " +
                    "cmd app_hibernation set-state $packageName false 2>/dev/null"
            )
        }
    }
}
