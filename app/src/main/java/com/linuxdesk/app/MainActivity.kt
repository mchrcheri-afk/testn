package com.linuxdesk.app

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linuxdesk.app.core.LinuxVmService
import com.linuxdesk.app.core.QemuEngineManager
import com.linuxdesk.app.core.VmLaunchConfig
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

private val BgDark = Color(0xFF0D0E12)
private val CardGlass = Color(0xFF171923).copy(alpha = 0.88f)
private val BorderGlass = Color(0xFF2D3142)
private val AccentPurple = Color(0xFF7C3AED)
private val AccentPurpleLight = Color(0xFFA855F7)
private val TextPrimary = Color(0xFFF3F4F6)
private val TextSecondary = Color(0xFF9CA3AF)
private val SafeGreen = Color(0xFF10B981)

data class LinuxVm(
    val id: String,
    val name: String,
    val distroTag: String,
    val ramGb: Int,
    val cpuCores: Int,
    val diskGb: Int,
    val isoName: String,
    val isoUri: Uri? = null,
    val status: String
)

enum class AppScreen { DASHBOARD, WIZARD, WORKSPACE }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        primary = AccentPurple,
                        background = BgDark,
                        surface = CardGlass,
                        onBackground = TextPrimary,
                        onSurface = TextPrimary
                    )
                ) {
                    LinuxDeskApp()
                }
            }
        }
    }
}

@Composable
fun LinuxDeskApp() {
    val context = LocalContext.current
    val engineManager = remember { QemuEngineManager(context) }
    var currentScreen by remember { mutableStateOf(AppScreen.DASHBOARD) }
    var activeVm by remember { mutableStateOf<LinuxVm?>(null) }

    val vmList = remember {
        mutableStateListOf(
            LinuxVm(
                id = "ubuntu_default",
                name = "Ubuntu 24.04 Desktop",
                distroTag = "Ubuntu",
                ramGb = 6,
                cpuCores = 4,
                diskGb = 30,
                isoName = "ubuntu-24.04-desktop-arm64.iso",
                status = "جاهز للتشغيل"
            ),
            LinuxVm(
                id = "kali_default",
                name = "Kali Linux ARM64",
                distroTag = "Kali",
                ramGb = 4,
                cpuCores = 4,
                diskGb = 20,
                isoName = "kali-linux-2026-arm64.iso",
                status = "حالة محفوظة"
            )
        )
    }

    Surface(modifier = Modifier.fillMaxSize(), color = BgDark) {
        when (currentScreen) {
            AppScreen.DASHBOARD -> DashboardScreen(
                vms = vmList,
                qemuInstalled = engineManager.isQemuBinaryInstalled(),
                onAddVmClick = { currentScreen = AppScreen.WIZARD },
                onStartVmClick = { vm ->
                    activeVm = vm
                    currentScreen = AppScreen.WORKSPACE
                }
            )
            AppScreen.WIZARD -> CreateVmWizardScreen(
                onBack = { currentScreen = AppScreen.DASHBOARD },
                onCreateAndLaunch = { newVm ->
                    vmList.add(0, newVm)
                    activeVm = newVm
                    currentScreen = AppScreen.WORKSPACE
                }
            )
            AppScreen.WORKSPACE -> WorkspaceScreen(
                vm = activeVm ?: vmList.first(),
                engineManager = engineManager,
                onExit = {
                    engineManager.stopVm()
                    val stopIntent = Intent(context, LinuxVmService::class.java).apply {
                        action = LinuxVmService.ACTION_STOP
                    }
                    context.startService(stopIntent)
                    currentScreen = AppScreen.DASHBOARD
                }
            )
        }
    }
}

@Composable
fun DashboardScreen(
    vms: List<LinuxVm>,
    qemuInstalled: Boolean,
    onAddVmClick: () -> Unit,
    onStartVmClick: (LinuxVm) -> Unit
) {
    val context = LocalContext.current
    val specs = remember { getDeviceSpecs(context) }

    Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Brush.linearGradient(listOf(AccentPurple, AccentPurpleLight))),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_linuxdesk_logo),
                            contentDescription = null,
                            tint = Color.Unspecified,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text("LinuxDesk", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                }

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = AccentPurple.copy(alpha = 0.2f),
                    border = BorderStroke(1.dp, AccentPurpleLight)
                ) {
                    Text(
                        "PRO",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        color = AccentPurpleLight,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = CardGlass),
                border = BorderStroke(1.dp, BorderGlass)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("موارد الهاتف الحية", color = TextSecondary, fontSize = 13.sp)
                        Text(
                            if (qemuInstalled) "محرك QEMU مدمج" else "وضع الواجهة (بانتظار QEMU)",
                            color = if (qemuInstalled) SafeGreen else AccentPurpleLight,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        SpecBadge("المعمارية", specs.abi)
                        SpecBadge("الرام المتاح", "${specs.availRamGb} / ${specs.totalRamGb} GB")
                        SpecBadge("المساحة الحرة", "${specs.freeStorageGb} GB")
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            Text(
                "الأنظمة المثبّتة (${vms.size})",
                color = TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(10.dp))

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 80.dp)
            ) {
                items(vms) { vm ->
                    VmItemCard(vm = vm, onStartClick = { onStartVmClick(vm) })
                }
            }
        }

        Button(
            onClick = onAddVmClick,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(54.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = AccentPurple)
        ) {
            Icon(Icons.Default.Add, contentDescription = null, tint = Color.White)
            Spacer(Modifier.width(8.dp))
            Text("إضافة نظام جديد (ISO)", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
        }
    }
}

@Composable
fun SpecBadge(label: String, value: String) {
    Column {
        Text(label, fontSize = 11.sp, color = TextSecondary)
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
    }
}

@Composable
fun VmItemCard(vm: LinuxVm, onStartClick: () -> Unit) {
    val distroIcon = when {
        vm.distroTag.contains("Ubuntu", ignoreCase = true) -> R.drawable.ic_distro_ubuntu
        vm.distroTag.contains("Kali", ignoreCase = true) -> R.drawable.ic_distro_kali
        else -> R.drawable.ic_distro_linux
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CardGlass),
        border = BorderStroke(1.dp, BorderGlass)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(id = distroIcon),
                        contentDescription = null,
                        tint = Color.Unspecified,
                        modifier = Modifier.size(34.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(vm.name, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF1F2433)
                ) {
                    Text(
                        vm.status,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        fontSize = 12.sp,
                        color = TextSecondary
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(
                "الرام: ${vm.ramGb} GB  •  الأنوية: ${vm.cpuCores}  •  القرص: ${vm.diskGb} GB",
                fontSize = 13.sp,
                color = TextSecondary
            )

            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onStartClick,
                    modifier = Modifier.weight(1f).height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentPurple)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("تشغيل سطح المكتب", fontWeight = FontWeight.SemiBold)
                }

                OutlinedButton(
                    onClick = { },
                    modifier = Modifier.height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, BorderGlass)
                ) {
                    Icon(Icons.Default.Settings, contentDescription = null, tint = TextSecondary)
                }
            }
        }
    }
}

@Composable
fun CreateVmWizardScreen(
    onBack: () -> Unit,
    onCreateAndLaunch: (LinuxVm) -> Unit
) {
    val context = LocalContext.current
    var selectedIsoUri by remember { mutableStateOf<Uri?>(null) }
    var selectedIsoName by remember { mutableStateOf("لم يتم اختيار ملف ISO بعد") }
    var hasSelectedIso by remember { mutableStateOf(false) }
    var systemName by remember { mutableStateOf("Ubuntu 24.04 ARM64") }
    var distroTag by remember { mutableStateOf("Ubuntu") }
    var ramSlider by remember { mutableFloatStateOf(4f) }
    var selectedCores by remember { mutableIntStateOf(4) }
    var selectedDisk by remember { mutableIntStateOf(30) }
    var shareDownloads by remember { mutableStateOf(true) }
    var enableVirgl by remember { mutableStateOf(true) }

    val isoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) { }

            selectedIsoUri = uri
            val fileName = getFileNameFromUri(context, uri)
            selectedIsoName = fileName
            hasSelectedIso = true
            when {
                fileName.contains("ubuntu", ignoreCase = true) -> {
                    systemName = "Ubuntu Desktop ARM64"
                    distroTag = "Ubuntu"
                }
                fileName.contains("kali", ignoreCase = true) -> {
                    systemName = "Kali Linux ARM64"
                    distroTag = "Kali"
                }
                else -> {
                    systemName = fileName.removeSuffix(".iso")
                    distroTag = "Linux"
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع", tint = TextPrimary)
            }
            Text("إنشاء نظام جديد", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
        }

        Spacer(Modifier.height(12.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = CardGlass),
                    border = BorderStroke(1.dp, BorderGlass)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("1. ملف النظام (ISO)", fontWeight = FontWeight.Bold, color = AccentPurpleLight)
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF11131B))
                                .border(1.dp, if (hasSelectedIso) SafeGreen else BorderGlass, RoundedCornerShape(12.dp))
                                .clickable { isoPicker.launch(arrayOf("*/*")) }
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(selectedIsoName, color = TextPrimary, fontSize = 14.sp, maxLines = 1)
                                Text(
                                    if (hasSelectedIso) "تم ربط ملف ISO بنجاح" else "اضغط لاختيار ملف .iso من الهاتف",
                                    color = if (hasSelectedIso) SafeGreen else TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                            Icon(Icons.Default.FolderOpen, contentDescription = null, tint = AccentPurpleLight)
                        }
                    }
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = CardGlass),
                    border = BorderStroke(1.dp, BorderGlass)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("2. تخصيص الموارد (مقترح لهاتفك)", fontWeight = FontWeight.Bold, color = AccentPurpleLight)
                        Spacer(Modifier.height(12.dp))

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("الذاكرة العشوائية (RAM)", color = TextSecondary, fontSize = 13.sp)
                            Text("${ramSlider.roundToInt()} GB (آمن)", color = SafeGreen, fontWeight = FontWeight.Bold)
                        }
                        Slider(
                            value = ramSlider,
                            onValueChange = { ramSlider = it },
                            valueRange = 2f..8f,
                            steps = 5,
                            colors = SliderDefaults.colors(thumbColor = AccentPurpleLight, activeTrackColor = AccentPurple)
                        )

                        Spacer(Modifier.height(8.dp))
                        Text("أنوية المعالج (CPU Cores)", color = TextSecondary, fontSize = 13.sp)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(2, 4, 6).forEach { cores ->
                                FilterChip(
                                    selected = selectedCores == cores,
                                    onClick = { selectedCores = cores },
                                    label = { Text("$cores أنوية") }
                                )
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        Text("القرص الافتراضي (qcow2 ديناميكي)", color = TextSecondary, fontSize = 13.sp)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(15, 30, 64).forEach { disk ->
                                FilterChip(
                                    selected = selectedDisk == disk,
                                    onClick = { selectedDisk = disk },
                                    label = { Text("$disk GB") }
                                )
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = CardGlass),
                    border = BorderStroke(1.dp, BorderGlass)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("3. خيارات ذكية", fontWeight = FontWeight.Bold, color = AccentPurpleLight)
                        Spacer(Modifier.height(8.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("مشاركة مجلد التنزيلات مع لينكس", color = TextPrimary, fontSize = 14.sp)
                            Switch(checked = shareDownloads, onCheckedChange = { shareDownloads = it })
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("تفعيل تسريع الرسوميات (VirGL)", color = TextPrimary, fontSize = 14.sp)
                            Switch(checked = enableVirgl, onCheckedChange = { enableVirgl = it })
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Button(
            onClick = {
                onCreateAndLaunch(
                    LinuxVm(
                        id = "vm_${System.currentTimeMillis()}",
                        name = systemName,
                        distroTag = distroTag,
                        ramGb = ramSlider.roundToInt(),
                        cpuCores = selectedCores,
                        diskGb = selectedDisk,
                        isoName = selectedIsoName,
                        isoUri = selectedIsoUri,
                        status = "جاهز"
                    )
                )
            },
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = AccentPurple)
        ) {
            Icon(Icons.Default.RocketLaunch, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("تثبيت وتشغيل النظام الآن", fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun WorkspaceScreen(
    vm: LinuxVm,
    engineManager: QemuEngineManager,
    onExit: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engineLog by engineManager.engineLogs.collectAsState()

    var dockExpanded by remember { mutableStateOf(true) }
    var trackpadMode by remember { mutableStateOf(false) }
    var showShortcutBar by remember { mutableStateOf(true) }
    var statusBanner by remember { mutableStateOf("") }

    LaunchedEffect(vm.id) {
        val serviceIntent = Intent(context, LinuxVmService::class.java).apply {
            action = LinuxVmService.ACTION_START
            putExtra(LinuxVmService.EXTRA_VM_NAME, vm.name)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(serviceIntent)
        } else {
            context.startService(serviceIntent)
        }

        scope.launch {
            engineManager.startVm(
                VmLaunchConfig(
                    vmId = vm.id,
                    name = vm.name,
                    isoUri = vm.isoUri,
                    ramMb = vm.ramGb * 1024,
                    cpuCores = vm.cpuCores,
                    diskGb = vm.diskGb
                )
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF090A0F))
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                Icons.Default.DesktopWindows,
                contentDescription = null,
                tint = AccentPurpleLight,
                modifier = Modifier.size(56.dp)
            )
            Spacer(Modifier.height(12.dp))
            Text(vm.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            Spacer(Modifier.height(6.dp))
            Text(
                "الملف: ${vm.isoName} | RAM: ${vm.ramGb}GB | CPU: ${vm.cpuCores}",
                fontSize = 13.sp,
                color = TextSecondary
            )
            Spacer(Modifier.height(14.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = CardGlass,
                border = BorderStroke(1.dp, BorderGlass)
            ) {
                Text(
                    if (statusBanner.isNotEmpty()) statusBanner else engineLog,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    fontSize = 12.sp,
                    color = AccentPurpleLight
                )
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(CardGlass)
                .border(1.dp, BorderGlass, RoundedCornerShape(24.dp))
                .padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            IconButton(onClick = { dockExpanded = !dockExpanded }, modifier = Modifier.size(36.dp)) {
                Icon(
                    if (dockExpanded) Icons.Default.ChevronRight else Icons.Default.Tune,
                    contentDescription = null,
                    tint = AccentPurpleLight
                )
            }
            if (dockExpanded) {
                IconButton(
                    onClick = { showShortcutBar = !showShortcutBar },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(Icons.Default.Keyboard, contentDescription = "لوحة المفاتيح", tint = TextPrimary)
                }
                IconButton(
                    onClick = {
                        trackpadMode = !trackpadMode
                        statusBanner = if (trackpadMode) "تم التبديل إلى وضع لوحة التتبع (Trackpad)" else "تم التبديل إلى اللمس المباشر"
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(Icons.Default.Mouse, contentDescription = "الفأرة", tint = if (trackpadMode) SafeGreen else TextPrimary)
                }
                IconButton(
                    onClick = { statusBanner = "تم حفظ لقطة الحالة (Snapshot) بنجاح" },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(Icons.Default.CameraAlt, contentDescription = "لقطة حالة", tint = TextPrimary)
                }
                IconButton(
                    onClick = onExit,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFEF4444).copy(alpha = 0.2f))
                ) {
                    Icon(Icons.Default.PowerSettingsNew, contentDescription = "إغلاق", tint = Color(0xFFEF4444))
                }
            }
        }

        if (showShortcutBar) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 14.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(CardGlass)
                    .border(1.dp, BorderGlass, RoundedCornerShape(14.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("Ctrl", "Alt", "Tab", "Esc", "Super").forEach { keyLabel ->
                    Surface(
                        modifier = Modifier.clickable { statusBanner = "تم إرسال مفتاح: $keyLabel" },
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFF232736)
                    ) {
                        Text(
                            keyLabel,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                    }
                }
            }
        }
    }
}

data class DeviceSpecs(val abi: String, val totalRamGb: String, val availRamGb: String, val freeStorageGb: String)

private fun getDeviceSpecs(context: Context): DeviceSpecs {
    val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
    val actManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val memInfo = ActivityManager.MemoryInfo()
    actManager.getMemoryInfo(memInfo)
    val totalGb = String.format(Locale.US, "%.1f", memInfo.totalMem / (1024.0 * 1024.0 * 1024.0))
    val availGb = String.format(Locale.US, "%.1f", memInfo.availMem / (1024.0 * 1024.0 * 1024.0))

    val stat = StatFs(Environment.getDataDirectory().path)
    val freeBytes = stat.availableBlocksLong * stat.blockSizeLong
    val freeGb = String.format(Locale.US, "%.1f", freeBytes / (1024.0 * 1024.0 * 1024.0))

    return DeviceSpecs(abi, totalGb, availGb, freeGb)
}

private fun getFileNameFromUri(context: Context, uri: Uri): String {
    var result: String? = null
    if (uri.scheme == "content") {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) result = cursor.getString(index)
            }
        }
    }
    return result ?: uri.lastPathSegment ?: "linux-system.iso"
}
