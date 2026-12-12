package com.nobg.app.ui

import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nobg.app.shell.PrivilegedShell
import com.nobg.app.shizuku.ShizukuManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Các danh sách hệ thống có thể xem qua ADB/Shizuku */
enum class SystemListType(
    val title: String,
    val subtitle: String,
    val purpose: String
) {
    DOZE_WHITELIST(
        "🛡️ Doze Whitelist",
        "App được miễn khỏi chế độ ngủ sâu (Doze)",
        "Danh sách các ứng dụng được hệ thống miễn khỏi chế độ Doze — khi máy ở trạng thái ngủ sâu, các app này vẫn được chạy nền, giữ mạng và nhận thông báo gần như bình thường.\n\nApp không nằm trong danh sách sẽ bị \"đóng băng\" tạm thời khi màn hình tắt để tiết kiệm pin.\n\nDanh sách thường gồm: launcher, đồng hồ/báo thức, app nhắn tin quan trọng, Google Play Services...\n\nNOBG có thể thêm/xóa app khỏi danh sách này qua lệnh dumpsys deviceidle whitelist +pkg / -pkg."
    ),
    NETWORK_WHITELIST(
        "📶 Data Saver Whitelist",
        "App được dùng dữ liệu nền khi Data Saver bật",
        "Danh sách ứng dụng được phép dùng dữ liệu nền khi bật chế độ hạn chế dữ liệu nền (Data Saver / restrictBackground) hoặc khi máy ở Doze.\n\nApp không nằm trong whitelist sẽ bị chặn truy cập mạng khi chạy nền — tương đương việc \"không cho app chạy mạng ngầm\" rất hiệu quả để tiết kiệm pin và data.\n\nDump cũng chứa blacklist — app bị chặn dữ liệu nền kể cả khi bình thường."
    ),
    STANDBY_BUCKETS(
        "🪫 App Standby Buckets",
        "Mức ưu tiên chạy nền của từng app",
        "Hệ thống phân loại từng ứng dụng vào 6 nhóm theo tần suất sử dụng:\n• active — đang dùng\n• working_set — hay dùng\n• frequent — thường xuyên\n• rare — ít dùng\n• restricted — hạn chế tối đa\n• never — chưa từng dùng\n\nApp ở nhóm càng thấp càng bị giới hạn job nền, truy cập mạng và báo thức.\n\nNOBG có thể ép một app vào nhóm \"restricted\" bằng lệnh am set-standby-bucket để ngăn chạy nền, không cần bật chế độ tiết kiệm pin."
    ),
    BACKGROUND_APP_OPS(
        "🚫 AppOps Nền bị chặn",
        "App đang bị chặn chạy nền qua AppOps",
        "Danh sách các ứng dụng đang bị chặn các thao tác nền qua AppOps:\n• RUN_IN_BACKGROUND — không cho chạy nền\n• START_FOREGROUND — không cho tự mở dịch vụ nổi\n• RUN_ANY_IN_BACKGROUND — không cho chạy nền mọi lúc\n\nĐây CHÍNH LÀ cơ chế NOBG dùng để chặn app chạy ngầm (appops set ... deny).\n\nApp bị chặn 3 thao tác này gần như không thể chạy ngầm, không gọi điện thoại/tin nhắn trong nền, không gửi dữ liệu nền."
    ),
    USAGE_STATS_ACCESS(
        "📊 Usage Stats Access",
        "App được cấp quyền đọc thống kê sử dụng",
        "Danh sách ứng dụng được cấp quyền đọc thống kê sử dụng (PACKAGE_USAGE_STATS) — biết app nào được mở khi nào, dùng bao lâu, tần suất...\n\nQuyền này cấp qua lệnh pm grant <pkg> android.permission.PACKAGE_USAGE_STATS (cần ADB/Shizuku) hoặc từ màn hình cấp quyền trong Cài đặt.\n\nNOBG tự cấp cho chính nó để theo dõi app đang chạy và thống kê thời gian sử dụng màn hình."
    ),
    NOTIFICATION_LISTENERS(
        "🔔 Notification Listeners",
        "App được phép đọc mọi thông báo",
        "Các ứng dụng được phép đọc toàn bộ thông báo trên máy (NotificationListenerService) — gồm cả nội dung tin nhắn.\n\nNOBG nằm trong danh sách này để đọc thông báo bằng giọng nói và tóm tắt bằng AI.\n\nĐây là quyền rất nhạy cảm về quyền riêng tư — chỉ nên cấp cho ứng dụng đáng tin cậy."
    ),
    ACCESSIBILITY_SERVICES(
        "♿ Accessibility Services",
        "Dịch vụ trợ năng đang bật",
        "Danh sách các dịch vụ trợ năng (AccessibilityService) đang được bật.\n\nDịch vụ trợ năng có quyền rất mạnh: đọc toàn bộ nội dung trên màn hình, thao tác thay người dùng (bấm nút, nhập chữ)...\n\nChỉ nên bật cho ứng dụng bạn tin tưởng tuyệt đối. NOBG không sử dụng dịch vụ trợ năng."
    ),
    DEVICE_ADMINS(
        "🏛️ Device Admins",
        "App quản trị thiết bị đang kích hoạt",
        "Danh sách các ứng dụng được cấp quyền Quản trị viên thiết bị (Device Administrator).\n\nQuyền này rất mạnh: khóa màn hình, xóa toàn bộ dữ liệu máy (factory reset), đổi mật khẩu, theo dõi hoạt động...\n\nChỉ nên kích hoạt cho ứng dụng bạn tin tưởng tuyệt đối (như Find My Device, ứng dụng bảo mật của cơ quan).\n\nBạn có thể quản lý tại Cài đặt → Bảo mật → Ứng dụng quản trị thiết bị.\n\nNOBG không yêu cầu quyền này."
    ),
    APP_HIBERNATION(
        "😴 App Hibernation",
        "App bị đưa vào ngủ đông (Android 12+)",
        "App Hibernation là tính năng từ Android 12: khi một ứng dụng không được mở trong nhiều tuần, hệ thống tự động \"ngủ đông\" nó — thu hồi quyền đã cấp, xóa bộ nhớ đệm, đóng băng để giải phóng tài nguyên.\n\nApp bị ngủ đông sẽ: mất quyền đã cấp, không chạy nền, không nhận thông báo cho đến khi bạn mở lại.\n\nDanh sách này cho biết app nào đang ở trạng thái ngủ đông. Không hỗ trợ trên máy chạy Android dưới 12."
    )
}

private data class SystemListItem(
    val title: String,
    val subtitle: String,
    val badge: String? = null,
    val badgeColor: Color? = null
)

private sealed class LoadState {
    data object Loading : LoadState()
    data class Success(val items: List<SystemListItem>) : LoadState()
    data class Error(val message: String) : LoadState()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SystemListsScreen(onBack: () -> Unit) {
    var selectedType by remember { mutableStateOf<SystemListType?>(null) }
    var infoType by remember { mutableStateOf<SystemListType?>(null) }

    // Back khi đang xem chi tiết một danh sách: quay về danh sách các loại
    BackHandler(enabled = selectedType != null) {
        selectedType = null
    }

    if (selectedType != null) {
        SystemListDetailScreen(
            type = selectedType!!,
            onBack = { selectedType = null },
            onShowInfo = { infoType = selectedType!! }
        )
    } else {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = { Text("Danh sách hệ thống", fontWeight = FontWeight.SemiBold) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Quay lại")
                        }
                    }
                )
            }
        ) { padding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .widthIn(max = PremiumDimens.ContentMaxWidth),
                contentPadding = PaddingValues(horizontal = PremiumDimens.ScreenGutter, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Text(
                        "Xem các danh sách whitelist & phân loại của máy (đọc qua Shizuku/ADB).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        SystemListType.entries.forEachIndexed { index, type ->
                            PremiumNavigationRow(
                                title = type.title.substringAfter(" "),
                                subtitle = type.subtitle,
                                icon = Icons.AutoMirrored.Filled.ListAlt,
                                accent = listOf(
                                    PremiumAccent.Blue,
                                    PremiumAccent.Green,
                                    PremiumAccent.Orange,
                                    PremiumAccent.Purple,
                                    PremiumAccent.Pink,
                                    PremiumAccent.Teal
                                )[index % 6],
                                onClick = { selectedType = type }
                            )
                            if (index < SystemListType.entries.lastIndex) PremiumInsetDivider()
                        }
                    }
                }
            }
        }
    }

    infoType?.let { type ->
        InfoDialog(type = type, onDismiss = { infoType = null })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SystemListDetailScreen(
    type: SystemListType,
    onBack: () -> Unit,
    onShowInfo: () -> Unit
) {
    val context = LocalContext.current
    var state by remember(type) { mutableStateOf<LoadState>(LoadState.Loading) }
    var reloadKey by remember { mutableStateOf(0) }

    LaunchedEffect(type, reloadKey) {
        state = LoadState.Loading
        state = withContext(Dispatchers.IO) {
            try {
                if (!ShizukuManager.ensurePrivilegedBackend()) {
                    LoadState.Error("Chưa có quyền shell — hãy bật Shizuku hoặc kết nối ADB trong Cài đặt trước.")
                } else {
                    LoadState.Success(loadList(type, context))
                }
            } catch (e: Exception) {
                LoadState.Error("Không đọc được danh sách: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(type.title.substringAfter(" "), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Quay lại")
                    }
                },
                actions = {
                    IconButton(onClick = onShowInfo) {
                        Icon(Icons.Filled.Info, contentDescription = "Thông tin danh sách")
                    }
                }
            )
        }
    ) { padding ->
        when (val s = state) {
            is LoadState.Loading -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(10.dp))
                        Text("Đang đọc dữ liệu hệ thống...", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            is LoadState.Error -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("⚠️", fontSize = 32.sp)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            s.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { reloadKey++ }) {
                            Text("🔄 Thử lại")
                        }
                    }
                }
            }
            is LoadState.Success -> {
                if (s.items.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(padding),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "Danh sách trống — không có app nào.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item {
                            Text(
                                "${s.items.size} mục trong danh sách",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 8.dp)
                            )
                        }
                        items(s.items) { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        MaterialTheme.colorScheme.surfaceContainerLow,
                                        RoundedCornerShape(12.dp)
                                    )
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        item.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        item.subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                item.badge?.let { badge ->
                                    Text(
                                        badge,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = item.badgeColor ?: MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(
                                                (item.badgeColor ?: MaterialTheme.colorScheme.primary).copy(alpha = 0.12f)
                                            )
                                            .padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoDialog(type: SystemListType, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.Info, contentDescription = null) },
        title = { Text(type.title, fontWeight = FontWeight.SemiBold) },
        text = {
            Text(type.purpose, style = MaterialTheme.typography.bodyMedium)
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Đã hiểu")
            }
        }
    )
}

// ─────────────────────────────────────────────────────────────
// DATA LOADERS (chạy trên Dispatchers.IO)
// ─────────────────────────────────────────────────────────────

private suspend fun loadList(type: SystemListType, context: Context): List<SystemListItem> {
    return when (type) {
        SystemListType.DOZE_WHITELIST -> loadDozeWhitelist(context)
        SystemListType.NETWORK_WHITELIST -> loadNetworkWhitelist(context)
        SystemListType.STANDBY_BUCKETS -> loadStandbyBuckets(context)
        SystemListType.BACKGROUND_APP_OPS -> loadBackgroundAppOps(context)
        SystemListType.USAGE_STATS_ACCESS -> loadUsageStatsAccess(context)
        SystemListType.NOTIFICATION_LISTENERS -> loadNotificationListeners(context)
        SystemListType.ACCESSIBILITY_SERVICES -> loadAccessibilityServices(context)
        SystemListType.DEVICE_ADMINS -> loadDeviceAdmins(context)
        SystemListType.APP_HIBERNATION -> loadAppHibernation(context)
    }
}

private suspend fun execShell(cmd: String): String {
    val out = PrivilegedShell.exec(cmd)
    if (out.startsWith("ERROR")) throw RuntimeException(out.removePrefix("ERROR:").trim())
    return out
}

private fun labelOf(context: Context, pkg: String): String {
    return try {
        val pm = context.packageManager
        val label = pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
        if (label.isBlank()) pkg else label
    } catch (_: Exception) {
        pkg
    }
}

private suspend fun loadUidToPackageMap(): Map<Int, String> {
    val out = execShell("pm list packages -U")
    return out.lineSequence()
        .mapNotNull { line ->
            val m = Regex("package:(\\S+)\\s+uid:(\\d+)").find(line) ?: return@mapNotNull null
            m.groupValues[2].toIntOrNull()?.let { it to m.groupValues[1] }
        }
        .toMap()
}

// 🛡️ Doze Whitelist
private suspend fun loadDozeWhitelist(context: Context): List<SystemListItem> {
    val out = execShell("dumpsys deviceidle whitelist")
    val items = mutableListOf<SystemListItem>()
    out.lineSequence().forEach { line ->
        val t = line.trim()
        if (t.isBlank()) return@forEach

        // Modern Android CSV format: "system-excidle,com.pkg,10123" / "system,com.pkg,10123" / "user,com.pkg,10123"
        val csvParts = t.split(',')
        if (csvParts.size >= 2 && csvParts[1].contains('.')) {
            val tag = csvParts[0].trim().lowercase()
            val pkg = csvParts[1].trim()
            val badge = when {
                tag.startsWith("user") -> "Người dùng"
                tag.startsWith("temp") -> "Tạm thời"
                else -> "Hệ thống"
            }
            val color = when {
                tag.startsWith("user") -> Color(0xFF2E7D32)
                tag.startsWith("temp") -> Color(0xFFF9A825)
                else -> Color(0xFF1565C0)
            }
            items.add(
                SystemListItem(
                    title = labelOf(context, pkg),
                    subtitle = pkg,
                    badge = badge,
                    badgeColor = color
                )
            )
            return@forEach
        }

        // Legacy colon format
        val pkgPart = when {
            t.startsWith("system whitelist:", ignoreCase = true) || t.startsWith("system idle whitelist:", ignoreCase = true) -> t.substringAfter(":").trim()
            t.startsWith("user whitelist:", ignoreCase = true) -> t.substringAfter(":").trim()
            t.startsWith("temp whitelist:", ignoreCase = true) || t.startsWith("temporary whitelist:", ignoreCase = true) -> t.substringAfter(":").trim()
            else -> null
        }
        pkgPart?.split(',')?.map { it.trim() }?.filter { it.isNotBlank() }?.forEach { pkg ->
            val base = pkg.substringBefore("(").trim()
            val isTemp = t.startsWith("temp", ignoreCase = true)
            val isSys = t.startsWith("system", ignoreCase = true)
            items.add(
                SystemListItem(
                    title = labelOf(context, base),
                    subtitle = base,
                    badge = if (isTemp) "Tạm thời" else if (isSys) "Hệ thống" else "Người dùng"
                )
            )
        }
    }
    return items.distinctBy { it.subtitle }.sortedBy { it.title.lowercase() }
}

// 📶 Data Saver Whitelist/Blacklist
private suspend fun loadNetworkWhitelist(context: Context): List<SystemListItem> {
    val out = execShell("dumpsys netpolicy")
    val uidMap = loadUidToPackageMap()
    val items = mutableListOf<SystemListItem>()
    var section: String? = null
    out.lineSequence().forEach { line ->
        val t = line.trim()
        when {
            t.startsWith("restrictBackground whitelist:", ignoreCase = true) ||
                t.startsWith("Power save whitelist", ignoreCase = true) ||
                t.startsWith("Restrict background whitelist", ignoreCase = true) -> {
                section = "WHITELIST"
                return@forEach
            }
            t.startsWith("restrictBackground blacklist:", ignoreCase = true) ||
                t.startsWith("Restrict background blacklist", ignoreCase = true) -> {
                section = "BLACKLIST"
                return@forEach
            }
            t.startsWith("UID policies:", ignoreCase = true) -> {
                section = "UID_POLICIES"
                return@forEach
            }
            t.isBlank() || (!line.startsWith(" ") && !line.startsWith("\t") && section != null) -> {
                section = null
            }
        }

        if (section == "UID_POLICIES") {
            val uidMatch = Regex("UID=(\\d+)").find(t)
            val uid = uidMatch?.groupValues?.get(1)?.toIntOrNull() ?: return@forEach
            val pkg = uidMap[uid] ?: return@forEach
            val isAllow = t.contains("ALLOW_METERED_BACKGROUND", ignoreCase = true)
            val isReject = t.contains("REJECT_METERED_BACKGROUND", ignoreCase = true)
            if (isAllow || isReject) {
                items.add(
                    SystemListItem(
                        title = labelOf(context, pkg),
                        subtitle = pkg,
                        badge = if (isAllow) "Whitelist" else "Blacklist",
                        badgeColor = if (isAllow) Color(0xFF2E7D32) else Color(0xFFC62828)
                    )
                )
            }
        } else if (section != null && t.isNotEmpty()) {
            if (t.contains("false", ignoreCase = true)) return@forEach
            Regex("\\d{4,6}").findAll(t).forEach { m ->
                val uid = m.value.toIntOrNull() ?: return@forEach
                val pkg = uidMap[uid] ?: return@forEach
                items.add(
                    SystemListItem(
                        title = labelOf(context, pkg),
                        subtitle = pkg,
                        badge = if (section == "WHITELIST") "Whitelist" else "Blacklist",
                        badgeColor = if (section == "WHITELIST") Color(0xFF2E7D32) else Color(0xFFC62828)
                    )
                )
            }
        }
    }
    return items.distinctBy { it.subtitle + it.badge }.sortedBy { it.title.lowercase() }
}

private fun normalizeStandbyBucket(raw: String): String {
    val clean = raw.trim().lowercase()
    return when (clean) {
        "5", "exempted" -> "exempted"
        "10", "active" -> "active"
        "20", "working_set" -> "working_set"
        "30", "frequent" -> "frequent"
        "40", "rare" -> "rare"
        "45", "restricted" -> "restricted"
        "50", "never" -> "never"
        else -> clean
    }
}

// 🪫 Standby Buckets (chunked shell commands cho tốc độ cao)
private suspend fun loadStandbyBuckets(context: Context): List<SystemListItem> {
    val out = execShell("pm list packages -3")
    val pkgs = out.lineSequence()
        .mapNotNull { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("package:")) trimmed.removePrefix("package:").trim() else null
        }
        .toList()

    val bucketOrder = listOf("restricted", "rare", "frequent", "working_set", "active", "exempted", "never")
    val bucketColors = mapOf(
        "exempted" to Color(0xFF00897B),
        "active" to Color(0xFF2E7D32),
        "working_set" to Color(0xFF1565C0),
        "frequent" to Color(0xFFF9A825),
        "rare" to Color(0xFFEF6C00),
        "restricted" to Color(0xFFC62828),
        "never" to Color(0xFF757575)
    )
    val bucketLabels = mapOf(
        "exempted" to "Miễn trừ",
        "active" to "Đang dùng",
        "working_set" to "Hay dùng",
        "frequent" to "Thường xuyên",
        "rare" to "Ít dùng",
        "restricted" to "Hạn chế",
        "never" to "Chưa dùng"
    )

    val rawItems = mutableListOf<Pair<String, SystemListItem>>()
    pkgs.chunked(35).forEach { chunk ->
        val cmd = chunk.joinToString("; ") { pkg -> "echo PKG:$pkg:\$(am get-standby-bucket $pkg 2>/dev/null)" }
        val res = execShell(cmd)
        res.lineSequence().forEach { line ->
            if (!line.startsWith("PKG:")) return@forEach
            val parts = line.removePrefix("PKG:").split(":", limit = 2)
            if (parts.size < 2) return@forEach
            val pkg = parts[0].trim()
            val normalized = normalizeStandbyBucket(parts[1])
            if (normalized.isBlank() || normalized == "unknown") return@forEach
            rawItems.add(
                normalized to SystemListItem(
                    title = labelOf(context, pkg),
                    subtitle = pkg,
                    badge = bucketLabels[normalized] ?: normalized,
                    badgeColor = bucketColors[normalized]
                )
            )
        }
    }

    return rawItems
        .sortedWith(compareBy<Pair<String, SystemListItem>> {
            val idx = bucketOrder.indexOf(it.first)
            if (idx == -1) 99 else idx
        }.thenBy { it.second.title.lowercase() })
        .map { it.second }
}

// 🚫 AppOps nền bị chặn (dùng appops query-op siêu nhanh, tránh tràn Binder)
private suspend fun loadBackgroundAppOps(context: Context): List<SystemListItem> {
    val opsToCheck = listOf(
        "RUN_IN_BACKGROUND" to "BG",
        "RUN_ANY_IN_BACKGROUND" to "AnyBG",
        "START_FOREGROUND" to "FGS",
        "WAKE_LOCK" to "WakeLock"
    )
    val pkgToOps = linkedMapOf<String, MutableSet<String>>()

    for ((op, shortLabel) in opsToCheck) {
        for (mode in listOf("ignore", "deny")) {
            val out = try {
                execShell("appops query-op $op $mode 2>/dev/null")
            } catch (_: Exception) {
                ""
            }
            out.lineSequence().map { it.trim() }.filter { it.isNotBlank() && it.contains('.') && !it.startsWith("Error") }.forEach { pkg ->
                pkgToOps.getOrPut(pkg) { linkedSetOf() }.add(shortLabel)
            }
        }
    }

    return pkgToOps.map { (pkg, ops) ->
        SystemListItem(
            title = labelOf(context, pkg),
            subtitle = pkg,
            badge = ops.joinToString(" · "),
            badgeColor = Color(0xFFC62828)
        )
    }.sortedBy { it.title.lowercase() }
}

// 📊 Usage Stats granted (dùng appops query-op siêu nhanh)
private suspend fun loadUsageStatsAccess(context: Context): List<SystemListItem> {
    val out = execShell("appops query-op GET_USAGE_STATS allow 2>/dev/null")
    val pkgs = out.lineSequence()
        .map { it.trim() }
        .filter { it.isNotBlank() && it.contains('.') && !it.startsWith("Error") }
        .toSet()

    return pkgs.map { pkg ->
        SystemListItem(
            title = labelOf(context, pkg),
            subtitle = pkg,
            badge = "Đã cấp",
            badgeColor = Color(0xFF2E7D32)
        )
    }.sortedBy { it.title.lowercase() }
}

// 🔔 Notification Listeners
private suspend fun loadNotificationListeners(context: Context): List<SystemListItem> {
    val out = execShell("settings get secure enabled_notification_listeners")
    val trimmed = out.trim()
    if (trimmed.isBlank() || trimmed == "null") return emptyList()
    val pkgs = trimmed.split(':')
        .mapNotNull { comp -> comp.substringBefore('/').trim().takeIf { it.isNotBlank() && it.contains('.') } }
        .distinct()
    return pkgs.map { pkg ->
        SystemListItem(
            title = labelOf(context, pkg),
            subtitle = pkg,
            badge = "Listener",
            badgeColor = Color(0xFF1565C0)
        )
    }.sortedBy { it.title.lowercase() }
}

// ♿ Accessibility Services
private suspend fun loadAccessibilityServices(context: Context): List<SystemListItem> {
    val out = execShell("settings get secure enabled_accessibility_services")
    if (out.trim().isBlank() || out.trim().startsWith("null") || out.trim().startsWith("ERROR")) {
        return emptyList()
    }
    return out.split(':').mapNotNull { component ->
        val pkg = component.substringBefore('/').trim()
        if (pkg.isBlank()) null else SystemListItem(
            title = labelOf(context, pkg),
            subtitle = component.trim(),
            badge = "Bật",
            badgeColor = Color(0xFF2E7D32)
        )
    }.sortedBy { it.title.lowercase() }
}

// 🏛️ Device Admins
private suspend fun loadDeviceAdmins(context: Context): List<SystemListItem> {
    val out = execShell("dumpsys device_policy")
    val items = mutableListOf<SystemListItem>()
    var inSection = false
    out.lineSequence().forEach { line ->
        val t = line.trim()
        if (t.contains("Enabled Device Admins", ignoreCase = true) ||
            t.contains("Active Device Admins", ignoreCase = true)
        ) {
            inSection = true
            return@forEach
        }
        if (inSection && t.startsWith("mPasswordOwner")) {
            inSection = false
            return@forEach
        }
        if (inSection && t.isNotBlank()) {
            val pkg = Regex("ComponentInfo\\{([^/]+)/").find(t)?.groupValues?.get(1)
                ?: Regex("AdminInfo\\{([^/]+)/").find(t)?.groupValues?.get(1)
                ?: Regex("^Package\\s+(\\S+?)\\s*:?$").find(t)?.groupValues?.get(1)?.trimEnd(':')
                ?: return@forEach
            items.add(
                SystemListItem(
                    title = labelOf(context, pkg),
                    subtitle = pkg,
                    badge = "Quản trị viên",
                    badgeColor = Color(0xFFE65100)
                )
            )
        }
    }
    return items.distinctBy { it.subtitle }.sortedBy { it.title.lowercase() }
}

// 😴 App Hibernation (Android 12+)
private suspend fun loadAppHibernation(context: Context): List<SystemListItem> {
    val probeNew = try {
        execShell("cmd app_hibernation get-state android 2>&1").trim()
    } catch (_: Exception) {
        ""
    }
    val useNewCmd = probeNew == "true" || probeNew == "false"

    if (!useNewCmd) {
        val probeOld = try {
            execShell("cmd hibernation get-application-hibernation-state 0 android 2>&1").trim()
        } catch (e: Exception) {
            throw RuntimeException("Thiết bị không hỗ trợ App Hibernation (cần Android 12+): ${e.message}")
        }
        if (probeOld != "true" && probeOld != "false") {
            throw RuntimeException("Thiết bị không hỗ trợ App Hibernation: \"$probeOld\"")
        }
    }

    val out = execShell("pm list packages -3")
    val pkgs = out.lineSequence()
        .mapNotNull { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("package:")) trimmed.removePrefix("package:").trim() else null
        }
        .toList()

    val items = mutableListOf<SystemListItem>()
    pkgs.chunked(35).forEach { chunk ->
        val cmd = chunk.joinToString("; ") { pkg ->
            if (useNewCmd) {
                "echo PKG:$pkg:\$(cmd app_hibernation get-state $pkg 2>/dev/null)"
            } else {
                "echo PKG:$pkg:\$(cmd hibernation get-application-hibernation-state 0 $pkg 2>/dev/null)"
            }
        }
        val res = execShell(cmd)
        res.lineSequence().forEach { line ->
            if (!line.startsWith("PKG:")) return@forEach
            val parts = line.removePrefix("PKG:").split(":", limit = 2)
            if (parts.size < 2) return@forEach
            val pkg = parts[0].trim()
            if (parts[1].trim() == "true") {
                items.add(
                    SystemListItem(
                        title = labelOf(context, pkg),
                        subtitle = pkg,
                        badge = "Ngủ đông",
                        badgeColor = Color(0xFF6A1B9A)
                    )
                )
            }
        }
    }
    return items.sortedBy { it.title.lowercase() }
}
