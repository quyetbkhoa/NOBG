package com.nobg.app.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nobg.app.data.AppEntity
import com.nobg.app.data.BackgroundPowerState
import com.nobg.app.data.NobgMode
import com.nobg.app.data.NobgRepository
import com.nobg.app.shizuku.ShizukuManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import com.nobg.app.shell.PrivilegedShell
import com.nobg.app.shell.AdbDaemonInstaller

data class AppUiModel(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
    val isSystemApp: Boolean,
    val config: AppEntity?,
    val hasBackup: Boolean,
    val powerState: BackgroundPowerState = BackgroundPowerState.UNKNOWN,
    val isHidden: Boolean = false,
    val isDisabled: Boolean = false,
    val isFrozenShelf: Boolean = false,
    val isStrictLocked: Boolean = false,
    val installTimeMs: Long = 0L,
    val appSizeBytes: Long = 0L
)

enum class UserSystemFilterOption(val label: String) {
    USER_ONLY("Chỉ App User"),
    SYSTEM_ONLY("Chỉ App Hệ thống")
}

enum class DisabledFilterOption(val label: String) {
    DISABLED_ONLY("Chỉ Đã vô hiệu hóa"),
    ACTIVE_ONLY("Chỉ Chưa vô hiệu hóa")
}

enum class PowerStateFilterOption(val label: String) {
    RESTRICTED_ONLY("🔴 Hạn chế"),
    OPTIMIZED_ONLY("🟡 Tối ưu"),
    UNRESTRICTED_ONLY("🟢 Không hạn chế")
}

enum class NobgStateFilterOption(val label: String) {
    ENABLED_ONLY("Chỉ Đang bật NOBG"),
    DISABLED_ONLY("Chỉ Tắt NOBG")
}

enum class FrozenShelfFilterOption(val label: String) {
    FROZEN_SHELF_ONLY("🧊 Chỉ Kệ Đóng Bằng"),
    NOT_FROZEN_SHELF("Chỉ Chưa thêm Kệ")
}

enum class StrictLockFilterOption(val label: String) {
    STRICT_LOCKED_ONLY("Hạn chế tối đa"),
    NOT_STRICT_LOCKED("Chưa hạn chế tối đa")
}

enum class AppSortOption(val label: String) {
    NAME_ASC("Tên app (A-Z)"),
    INSTALL_TIME_DESC("Mới cài đặt / Cập nhật"),
    INSTALL_TIME_ASC("Cũ nhất"),
    SIZE_DESC("Dung lượng (Lớn nhất)"),
    SIZE_ASC("Dung lượng (Nhỏ nhất)")
}

enum class HiddenFilterOption(val label: String) {
    EXCLUDE_HIDDEN("Chưa ẩn (Mặc định)"),
    SHOW_HIDDEN_ONLY("Chỉ App đã ẩn"),
    ALL("Tất cả (Bao gồm app ẩn)")
}

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = NobgRepository(app)
    private val pm: PackageManager = app.packageManager
    private val powerManager = app.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val prefs = app.getSharedPreferences("nobg_prefs", Context.MODE_PRIVATE)

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery

    // Multi-Select Filter Flows
    val userSystemFilters = MutableStateFlow<Set<UserSystemFilterOption>>(emptySet())
    val disabledFilters = MutableStateFlow<Set<DisabledFilterOption>>(emptySet())
    val powerStateFilters = MutableStateFlow<Set<PowerStateFilterOption>>(emptySet())
    val nobgStateFilters = MutableStateFlow<Set<NobgStateFilterOption>>(emptySet())
    val frozenShelfFilters = MutableStateFlow<Set<FrozenShelfFilterOption>>(emptySet())
    val strictLockFilters = MutableStateFlow<Set<StrictLockFilterOption>>(emptySet())
    val hiddenFilter = MutableStateFlow(HiddenFilterOption.EXCLUDE_HIDDEN)
    val sortOption = MutableStateFlow(AppSortOption.NAME_ASC)

    val isRefreshing = MutableStateFlow(false)

    private val _toastEvent = MutableSharedFlow<String>()
    val toastEvent: SharedFlow<String> = _toastEvent.asSharedFlow()

    private val _hiddenPackages = MutableStateFlow<Set<String>>(loadHiddenPackages())
    val hiddenPackages: StateFlow<Set<String>> = _hiddenPackages

    private val _disabledPackages = MutableStateFlow<Set<String>>(emptySet())
    val disabledPackages: StateFlow<Set<String>> = _disabledPackages

    private val _strictLockedPackages = MutableStateFlow<Set<String>>(loadStrictLockedPackages())
    val strictLockedPackages: StateFlow<Set<String>> = _strictLockedPackages

    private val _bgControlStates = MutableStateFlow<Map<String, com.nobg.app.shizuku.AppBackgroundControlState>>(emptyMap())
    val bgControlStates: StateFlow<Map<String, com.nobg.app.shizuku.AppBackgroundControlState>> = _bgControlStates.asStateFlow()

    private val _installedApps = MutableStateFlow<List<AppUiModel>>(emptyList())
    private val _powerStatesMap = MutableStateFlow<Map<String, BackgroundPowerState>>(emptyMap())

    val shizukuReady = MutableStateFlow(false)
    val shellReady = MutableStateFlow(false)
    val activeBackend = MutableStateFlow(PrivilegedShell.Backend.NONE)

    private val _nobgModeEnabled = MutableStateFlow(repo.isMonitorServiceEnabled())
    val nobgModeEnabled: StateFlow<Boolean> = _nobgModeEnabled.asStateFlow()

    private val _freezerShelfEnabled = MutableStateFlow(repo.isFreezerShelfEnabled())
    val freezerShelfEnabled: StateFlow<Boolean> = _freezerShelfEnabled.asStateFlow()

    fun setNobgModeEnabled(enabled: Boolean) {
        repo.setMonitorServiceEnabled(enabled)
        _nobgModeEnabled.value = enabled
        if (!enabled) {
            nobgStateFilters.value = emptySet()
        }
        viewModelScope.launch(Dispatchers.IO) {
            com.nobg.app.service.MonitorService.syncServiceState(getApplication())
        }
    }

    fun setFreezerShelfEnabled(enabled: Boolean) {
        repo.setFreezerShelfEnabled(enabled)
        _freezerShelfEnabled.value = enabled
        if (!enabled) {
            frozenShelfFilters.value = emptySet()
        }
        viewModelScope.launch(Dispatchers.IO) {
            com.nobg.app.service.MonitorService.syncServiceState(getApplication())
        }
    }

    private val _enrichedApps: Flow<List<AppUiModel>> = combine(
        combine(_installedApps, repo.observeApps(), _powerStatesMap) { i, c, p -> Triple(i, c, p) },
        _hiddenPackages,
        _disabledPackages,
        _strictLockedPackages
    ) { (installed, configs, powerStates), hiddenSet, disabledSet, strictSet ->
        val configMap = configs.associateBy { it.packageName }
        installed.map { model ->
            val pState = powerStates[model.packageName] ?: BackgroundPowerState.OPTIMIZED
            val isHidden = model.packageName in hiddenSet
            val isDisabled = model.isDisabled || (model.packageName in disabledSet)
            val isFrozen = configMap[model.packageName]?.isFrozenShelf == true
            val isStrict = model.packageName in strictSet
            model.copy(
                config = configMap[model.packageName],
                powerState = pState,
                isHidden = isHidden,
                isDisabled = isDisabled,
                isFrozenShelf = isFrozen,
                isStrictLocked = isStrict
            )
        }
    }

    /** Unfiltered full list of installed apps for Dashboard Overview & Settings stats. */
    val allApps: StateFlow<List<AppUiModel>> = _enrichedApps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _filteredTypeAndDisabled = combine(
        _enrichedApps, _searchQuery, userSystemFilters, disabledFilters
    ) { apps, query, typeFilters, disabledF ->
        apps.filter { model ->
            val matchesQuery = query.isBlank() ||
                model.label.contains(query, ignoreCase = true) ||
                model.packageName.contains(query, ignoreCase = true)

            val matchesType = if (typeFilters.isEmpty()) true else {
                (UserSystemFilterOption.USER_ONLY in typeFilters && !model.isSystemApp) ||
                (UserSystemFilterOption.SYSTEM_ONLY in typeFilters && model.isSystemApp)
            }

            val matchesDisabled = if (disabledF.isEmpty()) true else {
                (DisabledFilterOption.DISABLED_ONLY in disabledF && model.isDisabled) ||
                (DisabledFilterOption.ACTIVE_ONLY in disabledF && !model.isDisabled)
            }

            matchesQuery && matchesType && matchesDisabled
        }
    }

    val appList: StateFlow<List<AppUiModel>> = combine(
        combine(_filteredTypeAndDisabled, powerStateFilters, nobgStateFilters) { a, p, n -> Triple(a, p, n) },
        frozenShelfFilters,
        strictLockFilters,
        hiddenFilter,
        sortOption
    ) { (apps, powerF, nobgF), shelfF, strictF, hiddenF, sortOpt ->
        apps
            .filter { model ->
                val matchesHidden = when (hiddenF) {
                    HiddenFilterOption.EXCLUDE_HIDDEN -> !model.isHidden
                    HiddenFilterOption.SHOW_HIDDEN_ONLY -> model.isHidden
                    HiddenFilterOption.ALL -> true
                }

                val matchesPower = if (powerF.isEmpty()) true else {
                    (PowerStateFilterOption.RESTRICTED_ONLY in powerF && model.powerState == BackgroundPowerState.RESTRICTED) ||
                    (PowerStateFilterOption.OPTIMIZED_ONLY in powerF && model.powerState == BackgroundPowerState.OPTIMIZED) ||
                    (PowerStateFilterOption.UNRESTRICTED_ONLY in powerF && model.powerState == BackgroundPowerState.UNRESTRICTED)
                }

                val matchesNobg = if (nobgF.isEmpty()) true else {
                    (NobgStateFilterOption.ENABLED_ONLY in nobgF && model.config?.enabled == true) ||
                    (NobgStateFilterOption.DISABLED_ONLY in nobgF && model.config?.enabled != true)
                }

                val matchesShelf = if (shelfF.isEmpty()) true else {
                    (FrozenShelfFilterOption.FROZEN_SHELF_ONLY in shelfF && model.isFrozenShelf) ||
                    (FrozenShelfFilterOption.NOT_FROZEN_SHELF in shelfF && !model.isFrozenShelf)
                }

                val matchesStrict = if (strictF.isEmpty()) true else {
                    (StrictLockFilterOption.STRICT_LOCKED_ONLY in strictF && model.isStrictLocked) ||
                    (StrictLockFilterOption.NOT_STRICT_LOCKED in strictF && !model.isStrictLocked)
                }

                matchesHidden && matchesPower && matchesNobg && matchesShelf && matchesStrict
            }
            .sortedWith { a, b ->
                when (sortOpt) {
                    AppSortOption.NAME_ASC -> a.label.lowercase().compareTo(b.label.lowercase())
                    AppSortOption.INSTALL_TIME_DESC -> b.installTimeMs.compareTo(a.installTimeMs)
                    AppSortOption.INSTALL_TIME_ASC -> a.installTimeMs.compareTo(b.installTimeMs)
                    AppSortOption.SIZE_DESC -> b.appSizeBytes.compareTo(a.appSizeBytes)
                    AppSortOption.SIZE_ASC -> a.appSizeBytes.compareTo(b.appSizeBytes)
                }
            }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeFilterCount: StateFlow<Int> = combine(
        combine(userSystemFilters, disabledFilters, powerStateFilters) { u, d, p -> u.size + d.size + p.size },
        nobgStateFilters,
        frozenShelfFilters,
        strictLockFilters,
        hiddenFilter
    ) { baseCount, nobgF, shelfF, strictF, hiddenF ->
        var count = baseCount + nobgF.size + shelfF.size + strictF.size
        if (hiddenF != HiddenFilterOption.EXCLUDE_HIDDEN) count++
        count
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    init {
        loadInstalledApps()
    }

    private fun loadHiddenPackages(): Set<String> {
        return prefs.getStringSet("hidden_packages", emptySet()) ?: emptySet()
    }

    private fun loadStrictLockedPackages(): Set<String> {
        return prefs.getStringSet("strict_locked_packages", emptySet()) ?: emptySet()
    }

    fun updateStrictLockedState(packageName: String, locked: Boolean) {
        val current = _strictLockedPackages.value.toMutableSet()
        if (locked) current.add(packageName) else current.remove(packageName)
        prefs.edit().putStringSet("strict_locked_packages", current).apply()
        _strictLockedPackages.value = current
    }

    fun loadBgControlState(packageName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            if (ShizukuManager.ensurePrivilegedBackend()) {
                val state = ShizukuManager.getAppBackgroundControlState(packageName)
                _bgControlStates.value = _bgControlStates.value + (packageName to state)
                if (state.isStrictLocked) {
                    updateStrictLockedState(packageName, true)
                }
            }
        }
    }

    fun setStrictBackgroundLock(packageName: String, label: String, lock: Boolean) {
        // 1. Optimistic update immediately so closing the dialog never loses state or lags filters
        val prev = _bgControlStates.value[packageName] ?: com.nobg.app.shizuku.AppBackgroundControlState()
        val optimistic = prev.copy(
            blockRunInBg = lock,
            blockWakeLock = lock,
            blockAutoWake = lock,
            isHibernated = lock,
            isStandbyRestricted = lock
        )
        _bgControlStates.value = _bgControlStates.value + (packageName to optimistic)
        updateStrictLockedState(packageName, lock)
        _powerStatesMap.value = _powerStatesMap.value + (
            packageName to if (lock) BackgroundPowerState.RESTRICTED else BackgroundPowerState.OPTIMIZED
        )

        // 2. Execute in viewModelScope (survives dialog dismissal!)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                ShizukuManager.setStrictBackgroundLock(packageName, lock)
                val updated = ShizukuManager.getAppBackgroundControlState(packageName)
                val effectiveLocked = if (lock) (updated.isStrictLocked || true) else updated.isStrictLocked
                _bgControlStates.value = _bgControlStates.value + (packageName to updated)
                updateStrictLockedState(packageName, effectiveLocked)
                loadPowerStateForApp(packageName)
                _toastEvent.emit(
                    if (lock) "Đã khóa chạy nền tối đa cho $label"
                    else "Đã mở khóa chạy nền cho $label"
                )
            } catch (e: Exception) {
                android.util.Log.e("MainVM", "Error setting strict background lock for $packageName", e)
                _toastEvent.emit("Lỗi thay đổi chế độ hạn chế tối đa: ${e.message ?: "lỗi hệ thống"}")
            }
        }
    }

    fun setBlockRunInBackground(packageName: String, block: Boolean) {
        val prev = _bgControlStates.value[packageName] ?: com.nobg.app.shizuku.AppBackgroundControlState()
        val next = prev.copy(blockRunInBg = block)
        _bgControlStates.value = _bgControlStates.value + (packageName to next)
        if (!block) updateStrictLockedState(packageName, false)
        viewModelScope.launch(Dispatchers.IO) {
            ShizukuManager.setBlockRunInBackground(packageName, block)
            val updated = ShizukuManager.getAppBackgroundControlState(packageName)
            _bgControlStates.value = _bgControlStates.value + (packageName to updated)
            updateStrictLockedState(packageName, updated.isStrictLocked)
        }
    }

    fun setBlockWakeLock(packageName: String, block: Boolean) {
        val prev = _bgControlStates.value[packageName] ?: com.nobg.app.shizuku.AppBackgroundControlState()
        val next = prev.copy(blockWakeLock = block)
        _bgControlStates.value = _bgControlStates.value + (packageName to next)
        if (!block) updateStrictLockedState(packageName, false)
        viewModelScope.launch(Dispatchers.IO) {
            ShizukuManager.setBlockWakeLock(packageName, block)
            val updated = ShizukuManager.getAppBackgroundControlState(packageName)
            _bgControlStates.value = _bgControlStates.value + (packageName to updated)
            updateStrictLockedState(packageName, updated.isStrictLocked)
        }
    }

    fun setBlockAutoWake(packageName: String, block: Boolean) {
        val prev = _bgControlStates.value[packageName] ?: com.nobg.app.shizuku.AppBackgroundControlState()
        val next = prev.copy(blockAutoWake = block)
        _bgControlStates.value = _bgControlStates.value + (packageName to next)
        if (!block) updateStrictLockedState(packageName, false)
        viewModelScope.launch(Dispatchers.IO) {
            ShizukuManager.setBlockAutoWake(packageName, block)
            val updated = ShizukuManager.getAppBackgroundControlState(packageName)
            _bgControlStates.value = _bgControlStates.value + (packageName to updated)
            updateStrictLockedState(packageName, updated.isStrictLocked)
        }
    }

    fun setAppHibernation(packageName: String, hibernate: Boolean) {
        val prev = _bgControlStates.value[packageName] ?: com.nobg.app.shizuku.AppBackgroundControlState()
        _bgControlStates.value = _bgControlStates.value + (packageName to prev.copy(isHibernated = hibernate))
        viewModelScope.launch(Dispatchers.IO) {
            ShizukuManager.setAppHibernation(packageName, hibernate)
            val updated = ShizukuManager.getAppBackgroundControlState(packageName)
            _bgControlStates.value = _bgControlStates.value + (packageName to updated)
        }
    }

    fun setReadInstalledAppsMode(
        packageName: String,
        label: String,
        mode: com.nobg.app.shizuku.ReadInstalledAppsMode,
        forceStopOnBlock: Boolean = true
    ) {
        val prev = _bgControlStates.value[packageName] ?: com.nobg.app.shizuku.AppBackgroundControlState()
        val isAllow = mode == com.nobg.app.shizuku.ReadInstalledAppsMode.ALLOW
        _bgControlStates.value = _bgControlStates.value + (
            packageName to prev.copy(
                readInstalledAppsMode = mode,
                readInstalledAppsUidSynced = true,
                usageStatsAllowed = if (isAllow) prev.usageStatsAllowed else false
            )
        )
        viewModelScope.launch(Dispatchers.IO) {
            try {
                ShizukuManager.setReadInstalledAppsMode(packageName, mode, forceStopOnBlock)
                val updated = ShizukuManager.getAppBackgroundControlState(packageName)
                _bgControlStates.value = _bgControlStates.value + (packageName to updated)
                val willForceStop = forceStopOnBlock && packageName != "com.nobg.app"
                val msg = when {
                    !updated.readInstalledAppsSupported ->
                        "ROM không hỗ trợ AppOp GET_INSTALLED_APPS (chỉ chặn được nếu có quyền OEM)"
                    isAllow ->
                        "Đã cho phép $label đọc danh sách ứng dụng"
                    mode == com.nobg.app.shizuku.ReadInstalledAppsMode.IGNORE ->
                        if (willForceStop) "Đã chặn $label (ignore · UID + Package) & ép dừng"
                        else "Đã chặn $label (ignore · UID + Package)"
                    else ->
                        if (willForceStop) "Đã chặn nghiêm ngặt $label (deny · UID + Package) & ép dừng"
                        else "Đã chặn nghiêm ngặt $label (deny · UID + Package)"
                }
                _toastEvent.emit(msg)
            } catch (e: Exception) {
                android.util.Log.e("MainVM", "Error setting read installed apps mode for $packageName", e)
                _toastEvent.emit("Lỗi cập nhật quyền đọc danh sách app: ${e.message ?: "lỗi hệ thống"}")
            }
        }
    }

    fun setAllowReadInstalledApps(packageName: String, label: String, allow: Boolean) {
        setReadInstalledAppsMode(
            packageName = packageName,
            label = label,
            mode = if (allow) com.nobg.app.shizuku.ReadInstalledAppsMode.ALLOW
            else com.nobg.app.shizuku.ReadInstalledAppsMode.IGNORE,
            forceStopOnBlock = !allow
        )
    }

    fun forceStopApp(packageName: String, label: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = ShizukuManager.forceStop(packageName)
            _toastEvent.emit(
                if (ok) "Đã ép dừng $label" else "Không thể ép dừng $label"
            )
        }
    }

    fun toggleHideApp(packageName: String, hide: Boolean) {
        val current = _hiddenPackages.value.toMutableSet()
        if (hide) {
            current.add(packageName)
        } else {
            current.remove(packageName)
        }
        prefs.edit().putStringSet("hidden_packages", current).apply()
        _hiddenPackages.value = current
    }

    fun reloadAllData() {
        viewModelScope.launch(Dispatchers.IO) {
            isRefreshing.value = true
            loadInstalledApps()
            refreshDisabledPackages()
            refreshPowerStates()
            isRefreshing.value = false
        }
    }

    private fun loadInstalledApps() {
        viewModelScope.launch(Dispatchers.IO) {
            val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            val models = apps
                .map { info: ApplicationInfo ->
                    val pkgInfo = try { pm.getPackageInfo(info.packageName, 0) } catch (_: Exception) { null }
                    val installTime = pkgInfo?.lastUpdateTime ?: pkgInfo?.firstInstallTime ?: 0L
                    val apkSize = try { java.io.File(info.sourceDir).length() } catch (_: Exception) { 0L }

                    AppUiModel(
                        packageName = info.packageName,
                        label = pm.getApplicationLabel(info).toString(),
                        icon = try { pm.getApplicationIcon(info) } catch (e: Exception) { null },
                        isSystemApp = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                        config = null,
                        hasBackup = false,
                        powerState = BackgroundPowerState.UNKNOWN,
                        isHidden = false,
                        isDisabled = !info.enabled,
                        installTimeMs = installTime,
                        appSizeBytes = apkSize
                    )
                }
            _installedApps.value = models
            refreshPowerStates()
            refreshDisabledPackages()
        }
    }

    fun refreshDisabledPackages() {
        viewModelScope.launch(Dispatchers.IO) {
            if (PrivilegedShell.isReady()) {
                try {
                    val disabledSet = ShizukuManager.getDisabledPackages()
                    _disabledPackages.value = disabledSet
                } catch (e: Exception) {
                    android.util.Log.e("MainVM", "Error refreshing disabled packages", e)
                }
            }
        }
    }

    fun setAppDisabled(packageName: String, disabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val backendReady = when (PrivilegedShell.activeBackend.value) {
                    PrivilegedShell.Backend.SHIZUKU ->
                        ShizukuManager.isShizukuRunning() &&
                            ShizukuManager.hasPermission() &&
                            PrivilegedShell.isReady()
                    PrivilegedShell.Backend.ADB -> PrivilegedShell.isReady()
                    PrivilegedShell.Backend.NONE -> false
                }
                if (backendReady && disabled) {
                    val (success, _) = ShizukuManager.disablePackageResult(packageName)
                    if (!success) {
                        val label = _installedApps.value.find { it.packageName == packageName }?.label ?: packageName
                        _toastEvent.emit("Không thể vô hiệu hóa $label: Ứng dụng này bị hệ thống Android bảo vệ.")
                    }
                } else if (backendReady) {
                    ShizukuManager.enablePackage(packageName)
                } else {
                    _toastEvent.emit("Cần kết nối Shizuku hoặc ADB để thay đổi trạng thái ứng dụng.")
                }
                refreshDisabledPackages()
            } catch (e: Exception) {
                android.util.Log.e("MainVM", "Error changing disabled state for $packageName", e)
                _toastEvent.emit("Không thể thay đổi trạng thái ứng dụng: ${e.message ?: "lỗi hệ thống"}")
            }
        }
    }

    fun clearAllFilters() {
        userSystemFilters.value = emptySet()
        disabledFilters.value = emptySet()
        powerStateFilters.value = emptySet()
        nobgStateFilters.value = emptySet()
        frozenShelfFilters.value = emptySet()
        strictLockFilters.value = emptySet()
        hiddenFilter.value = HiddenFilterOption.EXCLUDE_HIDDEN
        setSearchQuery("")
    }

    fun refreshPowerStates() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val isShizukuAvailable = PrivilegedShell.isReady()
                val currentApps = _installedApps.value
                val pkgList = currentApps.map { it.packageName }

                if (isShizukuAvailable) {
                    val resultMap = ShizukuManager.getAllAppPowerModes(pkgList)
                    _powerStatesMap.value = resultMap
                    val liveStrict = ShizukuManager.getStrictLockedPackages()
                    if (liveStrict.isNotEmpty()) {
                        val mergedStrict = (_strictLockedPackages.value + liveStrict)
                        prefs.edit().putStringSet("strict_locked_packages", mergedStrict).apply()
                        _strictLockedPackages.value = mergedStrict
                    }
                } else {
                    val resultMap = mutableMapOf<String, BackgroundPowerState>()
                    for (app in currentApps) {
                        val isIgnoringOpt = powerManager.isIgnoringBatteryOptimizations(app.packageName)
                        resultMap[app.packageName] = if (isIgnoringOpt) BackgroundPowerState.UNRESTRICTED else BackgroundPowerState.OPTIMIZED
                    }
                    _powerStatesMap.value = resultMap
                }
            } catch (e: Exception) {
                android.util.Log.e("MainVM", "Error refreshing power states", e)
            }
        }
        refreshDisabledPackages()
    }

    fun loadPowerStateForApp(packageName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val isShizukuAvailable = PrivilegedShell.isReady()
                val state = if (isShizukuAvailable) {
                    ShizukuManager.getPowerMode(packageName)
                } else {
                    if (powerManager.isIgnoringBatteryOptimizations(packageName)) BackgroundPowerState.UNRESTRICTED else BackgroundPowerState.OPTIMIZED
                }
                _powerStatesMap.value = _powerStatesMap.value + (packageName to state)
            } catch (e: Exception) {
                android.util.Log.e("MainVM", "Error loading power state for $packageName", e)
            }
        }
    }

    fun changePowerState(packageName: String, newState: BackgroundPowerState) {
        viewModelScope.launch(Dispatchers.IO) {
            // 1. Immediately update UI state
            _powerStatesMap.value = _powerStatesMap.value + (packageName to newState)
            try {
                if (PrivilegedShell.isReady()) {
                    repo.backupIfNeeded(packageName)
                    ShizukuManager.setPowerMode(packageName, newState)
                    delay(250)
                    loadPowerStateForApp(packageName)
                }
            } catch (e: Exception) {
                android.util.Log.e("MainVM", "Error changing power state for $packageName", e)
            }
        }
    }

    fun openAppInfoSettings(context: Context, packageName: String) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    fun openSystemBatterySettings(context: Context, packageName: String) {
        try {
            val intent = Intent("android.settings.VIEW_ADVANCED_POWER_USAGE_DETAIL").apply {
                data = Uri.parse("package:$packageName")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            try {
                val fallbackIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallbackIntent)
            } catch (_: Exception) {
            }
        }
    }

    fun setSearchQuery(q: String) { _searchQuery.value = q }

    fun toggleNobg(pkg: String, enable: Boolean, mode: NobgMode, delaySeconds: Int) {
        viewModelScope.launch {
            if (enable) repo.enableNobg(pkg, mode, delaySeconds) else repo.disableNobg(pkg)
            com.nobg.app.service.MonitorService.syncServiceState(getApplication())
        }
    }

    fun changeMode(pkg: String, mode: NobgMode) {
        viewModelScope.launch {
            repo.changeMode(pkg, mode)
            com.nobg.app.service.MonitorService.syncServiceState(getApplication())
        }
    }

    fun changeDelay(pkg: String, seconds: Int) {
        viewModelScope.launch { repo.changeDelay(pkg, seconds) }
    }

    fun resetApp(pkg: String) {
        viewModelScope.launch {
            repo.resetApp(pkg)
            com.nobg.app.service.MonitorService.syncServiceState(getApplication())
        }
    }

    fun resetAll() {
        viewModelScope.launch {
            repo.resetAll()
            com.nobg.app.service.MonitorService.syncServiceState(getApplication())
        }
    }

    fun refreshShizukuStatus() {
        refreshShellStatus()
    }

    fun refreshShellStatus() {
        val shizukuOk = ShizukuManager.isShizukuRunning() &&
            ShizukuManager.hasPermission() &&
            ShizukuManager.isServiceBound()
        shizukuReady.value = shizukuOk
        
        if (!shizukuOk) {
            PrivilegedShell.tryConnectAdb()
        }
        
        shellReady.value = PrivilegedShell.isReady()
        activeBackend.value = PrivilegedShell.activeBackend.value
        refreshPowerStates()
    }

    fun toggleFrozenShelf(packageName: String, addToShelf: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.toggleAppFrozenShelf(packageName, addToShelf)
            refreshDisabledPackages()
            com.nobg.app.service.MonitorService.syncServiceState(getApplication())
        }
    }

    fun connectAdbDaemon() {
        viewModelScope.launch(Dispatchers.IO) {
            PrivilegedShell.tryConnectAdb()
            shellReady.value = PrivilegedShell.isReady()
            activeBackend.value = PrivilegedShell.activeBackend.value
        }
    }
}
