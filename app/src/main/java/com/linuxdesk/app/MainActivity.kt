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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linuxdesk.app.core.LinuxVmService
import com.linuxdesk.app.core.QemuEngineManager
import com.linuxdesk.app.core.VmLaunchConfig
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream

private val BgDark = Color(0xFF000000)
private val CardGlass = Color(0xFF111111).copy(alpha = 0.92f)
private val BorderGlass = Color(0xFF2E2E2E)
private val AccentPurple = Color(0xFFFFFFFF)
private val AccentPurpleLight = Color(0xFFE5E5E5)
private val TextPrimary = Color(0xFFFFFFFF)
private val TextSecondary = Color(0xFFB3B3B3)
private val SafeGreen = Color(0xFFFFFFFF)
private val DangerRed = Color(0xFFD4D4D4)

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
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("distroTag", distroTag)
        put("ramGb", ramGb)
        put("cpuCores", cpuCores)
        put("diskGb", diskGb)
        put("isoName", isoName)
        put("isoUri", isoUri?.toString() ?: "")
        put("status", status)
    }

    companion object {
        fun fromJson(obj: JSONObject): LinuxVm {
            val uriStr = obj.optString("isoUri", "")
            return LinuxVm(
                id = obj.optString("id"),
                name = obj.optString("name", "Linux VM"),
                distroTag = obj.optString("distroTag", "Linux"),
                ramGb = obj.optInt("ramGb", 4),
                cpuCores = obj.optInt("cpuCores", 4),
                diskGb = obj.optInt("diskGb", 30),
                isoName = obj.optString("isoName", "linux.iso"),
                isoUri = if (uriStr.isNotBlank()) Uri.parse(uriStr) else null,
                status = obj.optString("status", "جاهز")
            )
        }
    }
}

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

private fun loadSavedVms(context: Context): List<LinuxVm> {
    val prefs = context.getSharedPreferences("linuxdesk_vms", Context.MODE_PRIVATE)
    val raw = prefs.getString("vms_json", null) ?: return emptyList()
    return try {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                add(LinuxVm.fromJson(arr.getJSONObject(i)))
            }
        }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun saveVms(context: Context, vms: List<LinuxVm>) {
    val arr = JSONArray().apply {
        vms.forEach { put(it.toJson()) }
    }
    context.getSharedPreferences("linuxdesk_vms", Context.MODE_PRIVATE)
        .edit()
        .putString("vms_json", arr.toString())
        .apply()
}

private fun deleteVmDiskIfExists(context: Context, vmId: String) {
    val diskFile = File(File(context.filesDir, "vms"), "${vmId}_disk.qcow2")
    if (diskFile.exists()) {
        diskFile.delete()
    }
}

@Composable
fun LinuxDeskApp() {
    val context = LocalContext.current
    val engineManager = remember { QemuEngineManager(context) }
    var currentScreen by remember { mutableStateOf(AppScreen.DASHBOARD) }
    var activeVm by remember { mutableStateOf<LinuxVm?>(null) }

    val vmList = remember {
        mutableStateListOf<LinuxVm>().apply {
            addAll(loadSavedVms(context))
        }
    }

    fun syncAndSave() {
        saveVms(context, vmList)
    }

    Surface(modifier = Modifier.fillMaxSize(), color = BgDark) {
        when (currentScreen) {
            AppScreen.DASHBOARD -> DashboardScreen(
                vms = vmList,
                qemuInstalled = engineManager.isQemuBinaryInstalled() || isQemuEngineReady(context),
                onAddVmClick = { currentScreen = AppScreen.WIZARD },
                onStartVmClick = { vm ->
                    activeVm = vm
                    currentScreen = AppScreen.WORKSPACE
                },
                onUpdateVm = { updated ->
                    val idx = vmList.indexOfFirst { it.id == updated.id }
                    if (idx >= 0) {
                        vmList[idx] = updated
                        syncAndSave()
                    }
                },
                onDeleteVm = { target ->
                    vmList.removeAll { it.id == target.id }
                    deleteVmDiskIfExists(context, target.id)
                    syncAndSave()
                },
                onClearAllVms = {
                    vmList.forEach { deleteVmDiskIfExists(context, it.id) }
                    vmList.clear()
                    syncAndSave()
                }
            )

            AppScreen.WIZARD -> CreateVmWizardScreen(
                onBack = { currentScreen = AppScreen.DASHBOARD },
                onCreateAndLaunch = { newVm ->
                    vmList.add(0, newVm)
                    syncAndSave()
                    activeVm = newVm
                    currentScreen = AppScreen.WORKSPACE
                }
            )

            AppScreen.WORKSPACE -> {
                val targetVm = activeVm
                if (targetVm == null) {
                    currentScreen = AppScreen.DASHBOARD
                } else {
                    WorkspaceScreen(
                        vm = targetVm,
                        engineManager = engineManager,
                        onExit = {
                            engineManager.stopVm()
                            val stopIntent = Intent(context, LinuxVmService::class.java).apply {
                                action = LinuxVmService.ACTION_STOP
                            }
                            context.startService(stopIntent)
                            activeVm = null
                            currentScreen = AppScreen.DASHBOARD
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun DashboardScreen(
    vms: List<LinuxVm>,
    qemuInstalled: Boolean,
    onAddVmClick: () -> Unit,
    onStartVmClick: (LinuxVm) -> Unit,
    onUpdateVm: (LinuxVm) -> Unit,
    onDeleteVm: (LinuxVm) -> Unit,
    onClearAllVms: () -> Unit
) {
    val context = LocalContext.current
    val specs = remember { getDeviceSpecs(context) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var editingVm by remember { mutableStateOf<LinuxVm?>(null) }
    var confirmClearAll by remember { mutableStateOf(false) }
    val qemuPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val result = runCatching {
                    val copiedPath = copyQemuPackageToInternal(context, uri)
                    val archiveFile = File(copiedPath)
                    val pkgDir = File(context.filesDir, "qemu_packages").apply { mkdirs() }
                    if (
                        archiveFile.name.endsWith(".tar.gz", ignoreCase = true) ||
                        archiveFile.name.endsWith(".tgz", ignoreCase = true)
                    ) {
                        extractTarGz(archiveFile, pkgDir)
                    }
                    applyQemuPermissions(context)
                    val ready = isQemuEngineReady(context)
                    if (ready) "QEMU extracted successfully" else "Copied, QEMU binary not found"
                }.getOrElse { "Import failed: ${it.message}" }
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, result, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = Color(0xFF131314),
                drawerContentColor = TextPrimary
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("إعدادات LinuxDesk", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        if (qemuInstalled) "QEMU (ARM64) engine ready" else "Waiting for QEMU (UI mode)",
                        fontSize = 12.sp,
                        color = if (qemuInstalled) SafeGreen else AccentPurpleLight
                    )
                    Spacer(modifier = Modifier.height(20.dp))

                    NavigationDrawerItem(
                        icon = { Icon(Icons.Default.AddCircleOutline, contentDescription = null) },
                        label = { Text("Add VM (ISO)") },
                        selected = false,
                        onClick = {
                            scope.launch { drawerState.close() }
                            onAddVmClick()
                        }
                    )
        NavigationDrawerItem(
            icon = { Icon(Icons.Default.Archive, contentDescription = null) },
            label = { Text("Import QEMU") },
            selected = false,
            onClick = {
                scope.launch { drawerState.close() }
                qemuPicker.launch(arrayOf("*/*"))
            }
        )

                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(color = BorderGlass)
                    Spacer(Modifier.height(8.dp))

                            NavigationDrawerItem(
            icon = { Icon(Icons.Default.DeleteSweep, contentDescription = null) },
            label = { Text("Delete all VMs", color = DangerRed) },
            selected = false,
            onClick = {
                if (vms.isNotEmpty()) {
                    scope.launch { drawerState.close() }
                    confirmClearAll = true
                }
            }
        )

                }
            }
        }
    ) {
        Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Default.Menu, contentDescription = "القائمة", tint = TextPrimary)
                        }
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF1E1F20)),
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
                        color = Color(0xFF1E1F20),
                        border = BorderStroke(1.dp, BorderGlass)
                    ) {
                        Text(
                            "PRO",
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            color = TextPrimary,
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
                            SpecBadge("الرام المتاح / الكلي", "${specs.availRamGb} / ${specs.totalRamGb} GB")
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

                if (vms.isEmpty()) {
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = CardGlass),
                        border = BorderStroke(1.dp, BorderGlass)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(Icons.Default.Computer, contentDescription = null, tint = AccentPurpleLight, modifier = Modifier.size(44.dp))
                            Spacer(Modifier.height(10.dp))
                            Text("لا توجد أنظمة مضافة بعد", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                            Spacer(Modifier.height(4.dp))
                            Text("افتح القائمة الجانبية لإضافة نظام ISO وتخصيص الموارد.", fontSize = 13.sp, color = TextSecondary)
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(vms, key = { it.id }) { vm ->
                            VmItemCard(
                                vm = vm,
                                onStartClick = { onStartVmClick(vm) },
                                onSettingsClick = { editingVm = vm }
                            )
                        }
                    }
                }
            }
        }
    }

    editingVm?.let { target ->
        VmSettingsDialog(
            vm = target,
            onDismiss = { editingVm = null },
            onSave = { updated ->
                onUpdateVm(updated)
                editingVm = null
            },
            onDelete = {
                onDeleteVm(target)
                editingVm = null
            }
        )
    }

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            containerColor = Color(0xFF171923),
            title = { Text("إزالة جميع الأنظمة؟", color = TextPrimary) },
            text = { Text("سيتم حذف جميع الأنظمة المحفوظة وأقراصها الافتراضية من التطبيق.", color = TextSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    onClearAllVms()
                    confirmClearAll = false
                }) {
                    Text("إزالة الكل", color = DangerRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAll = false }) {
                    Text("إلغاء", color = TextSecondary)
                }
            }
        )
    }
}

@Composable
fun VmSettingsDialog(
    vm: LinuxVm,
    onDismiss: () -> Unit,
    onSave: (LinuxVm) -> Unit,
    onDelete: () -> Unit
) {
    var name by remember(vm.id) { mutableStateOf(vm.name) }
    var ramGb by remember(vm.id) { mutableFloatStateOf(vm.ramGb.toFloat()) }
    var cpuCores by remember(vm.id) { mutableIntStateOf(vm.cpuCores) }
    var diskGb by remember(vm.id) { mutableIntStateOf(vm.diskGb) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF171923),
        title = { Text("إعدادات النظام", color = TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("اسم النظام") }
                )
                Text("الرام: ${ramGb.roundToInt()} GB", color = AccentPurpleLight, fontSize = 13.sp)
                Slider(
                    value = ramGb,
                    onValueChange = { ramGb = it },
                    valueRange = 2f..8f,
                    steps = 5
                )
                Text("أنوية المعالج", color = TextSecondary, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(2, 4, 6).forEach { c ->
                        FilterChip(selected = cpuCores == c, onClick = { cpuCores = c }, label = { Text("$c") })
                    }
                }
                Text("الذاكرة الداخلية الافتراضية", color = TextSecondary, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15, 30, 64).forEach { d ->
                        FilterChip(selected = diskGb == d, onClick =  { diskGb = d }, label = { Text("$d GB") })
                    }
                }
                TextButton(onClick = onDelete) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = DangerRed)
                    Spacer(Modifier.width(6.dp))
                    Text("إزالة هذا النظام", color = DangerRed)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        vm.copy(
                            name = name.trim().ifEmpty { vm.name },
                            ramGb = ramGb.roundToInt(),
                            cpuCores = cpuCores,
                            diskGb = diskGb
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = AccentPurple)
            ) {
                Text("حفظ")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء", color = TextSecondary)
            }
        }
    )
}

@Composable
fun SpecBadge(label: String, value: String) {
    Column {
        Text(label, fontSize = 11.sp, color = TextSecondary)
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Text(value, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
        }
    }
}

@Composable
fun VmItemCard(
    vm: LinuxVm,
    onStartClick: () -> Unit,
    onSettingsClick: () -> Unit
) {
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
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        painter = painterResource(id = distroIcon),
                        contentDescription = null,
                        tint = Color.Unspecified,
                        modifier = Modifier.size(34.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        vm.name,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF1F2433)
                ) {
                    Text(
                        vm.status,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        fontSize = 12.sp,
                        color = TextSecondary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Text(
                    "RAM: ${vm.ramGb} GB  •  CPU: ${vm.cpuCores} cores  •  Disk: ${vm.diskGb} GB",
                    fontSize = 13.sp,
                    color = TextSecondary
                )
            }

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
                    onClick = onSettingsClick,
                    modifier = Modifier.height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, BorderGlass)
                ) {
                    Icon(Icons.Default.Settings, contentDescription = "إعدادات النظام", tint = TextSecondary)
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
                        .background(DangerRed.copy(alpha = 0.2f))
                ) {
                    Icon(Icons.Default.PowerSettingsNew, contentDescription = "إغلاق", tint = DangerRed)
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
private fun copyQemuPackageToInternal(context: Context, uri: Uri): String {
    val pkgDir = File(context.filesDir, "qemu_packages").apply { mkdirs() }
    val fileName = getFileNameFromUri(context, uri).ifBlank { "vectras-vm-arm64-v8a.tar.gz" }
    val outFile = File(pkgDir, fileName)
    context.contentResolver.openInputStream(uri)?.use { input ->
        outFile.outputStream().use { output -> input.copyTo(output) }
    }
    return outFile.absolutePath
}
    fun isQemuEngineReady(context: Context): Boolean {
    val baseDir = File(context.filesDir, "qemu_packages")
    if (!baseDir.exists()) return false
    return baseDir.walkTopDown().any {
        it.isFile && (it.name == "qemu-system-aarch64" || it.name == "libqemu-system-aarch64.so")
    }
}
fun applyQemuPermissions(context: Context) {
    val baseDir = File(context.filesDir, "qemu_packages")
    if (!baseDir.exists()) return
    baseDir.walkTopDown().forEach { file ->
        if (file.isFile && (
            file.parentFile?.name == "bin" ||
            file.name.startsWith("qemu-") ||
            file.name.contains("qemu-system")
        )) {
            file.setReadable(true, false)
            file.setExecutable(true, false)
            try {
                Runtime.getRuntime().exec(arrayOf("chmod", "755", file.absolutePath)).waitFor()
            } catch (_: Exception) {
            }
        }
    }
}
suspend fun extractTarGz(archiveFile: File, destDir: File) = withContext(Dispatchers.IO) {
    val canonicalDest = destDir.canonicalFile
    GZIPInputStream(BufferedInputStream(FileInputStream(archiveFile))).use { gzipIn ->
        val header = ByteArray(512)
        while (true) {
            val readHeader = readFull(gzipIn, header, 512)
            if (readHeader < 512 || header.all { it == 0.toByte() }) break

            val name = parseTarString(header, 0, 100)
            val prefix = parseTarString(header, 345, 155)
            val entryName = if (prefix.isNotEmpty()) "$prefix/$name" else name
            val size = parseTarOctal(header, 124, 12)
            val typeFlag = header[156].toInt().toChar()

            val outFile = File(canonicalDest, entryName).canonicalFile
            if (!outFile.path.startsWith(canonicalDest.path + File.separator) && outFile != canonicalDest) {
                skipTarBytes(gzipIn, size)
                skipTarPadding(gzipIn, size)
                continue
            }

            if (typeFlag == '5' || entryName.endsWith("/")) {
                outFile.mkdirs()
            } else if (typeFlag == '0' || typeFlag == '\u0000') {
                outFile.parentFile?.mkdirs()
                FileOutputStream(outFile).use { out ->
                    var remaining = size
                    val buf = ByteArray(8192)
                    while (remaining > 0) {
                        val n = gzipIn.read(buf, 0, minOf(remaining, buf.size.toLong()).toInt())
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        remaining -= n
                    }
                }
            } else {
                skipTarBytes(gzipIn, size)
            }
            skipTarPadding(gzipIn, size)
        }
    }
}

private fun readFull(input: InputStream, buf: ByteArray, length: Int): Int {
    var total = 0
    while (total < length) {
        val r = input.read(buf, total, length - total)
        if (r <= 0) break
        total += r
    }
    return total
}

private fun parseTarString(buf: ByteArray, offset: Int, length: Int): String {
    val end = offset + length
    var i = offset
    while (i < end && buf[i] != 0.toByte()) i++
    return String(buf, offset, i - offset, Charsets.UTF_8).trim()
}

private fun parseTarOctal(buf: ByteArray, offset: Int, length: Int): Long {
    var value = 0L
    for (i in offset until offset + length) {
        val c = buf[i].toInt().toChar()
        if (c in '0'..'7') value = value * 8 + (c - '0')
    }
    return value
}

private fun skipTarBytes(input: InputStream, count: Long) {
    var remaining = count
    val buf = ByteArray(8192)
    while (remaining > 0) {
        val r = input.read(buf, 0, minOf(remaining, buf.size.toLong()).toInt())
        if (r <= 0) break
        remaining -= r
    }
}

private fun skipTarPadding(input: InputStream, size: Long) {
    val mod = (size % 512).toInt()
    if (mod != 0) skipTarBytes(input, (512 - mod).toLong())
}
