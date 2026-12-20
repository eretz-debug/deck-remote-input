@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)

package dev.deckremote.input

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var store: Store
    private var connection by mutableStateOf(Connection("", Connection.DEFAULT_PORT, ""))
    private var ping by mutableStateOf<DeckClient.Ping?>(null)
    private var scanMessage by mutableStateOf<String?>(null)

    private val scanLauncher = registerForActivityResult(ScanContract()) { result ->
        val text = result.contents ?: return@registerForActivityResult
        val parsed = Connection.fromQr(text)
        if (parsed == null) {
            scanMessage = "스팀덱 플러그인의 QR이 아니에요"
        } else {
            store.connection = parsed
            connection = parsed
            scanMessage = "${parsed.host}:${parsed.port} 저장됨"
            refreshPing()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        store = Store(this)
        connection = store.connection

        // Check the connection every few seconds while the app is visible.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    ping = DeckClient.ping(connection)
                    delay(5000)
                }
            }
        }

        setContent {
            AppTheme {
                MainScreen(
                    store = store,
                    connection = connection,
                    ping = ping,
                    scanMessage = scanMessage,
                    onScanMessageShown = { scanMessage = null },
                    onSaveConnection = {
                        store.connection = it
                        connection = it
                        refreshPing()
                    },
                    onScan = ::startScan,
                )
            }
        }
    }

    private fun refreshPing() {
        lifecycleScope.launch { ping = DeckClient.ping(connection) }
    }

    private fun startScan() {
        scanLauncher.launch(
            ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt("스팀덱 Deck Remote Input 메뉴의 QR을 비춰주세요")
                .setBeepEnabled(false)
                .setOrientationLocked(false),
        )
    }
}

@Composable
private fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
private fun MainScreen(
    store: Store,
    connection: Connection,
    ping: DeckClient.Ping?,
    scanMessage: String?,
    onScanMessageShown: () -> Unit,
    onSaveConnection: (Connection) -> Unit,
    onScan: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val snackbar = remember { SnackbarHostState() }

    var text by remember { mutableStateOf("") }
    var channel by remember { mutableStateOf(store.channel) }
    var whisperTarget by remember { mutableStateOf(store.whisperTarget) }
    var sendNow by remember { mutableStateOf(store.sendNow) }
    var chatMode by remember { mutableStateOf(store.chatMode) }
    var presets by remember { mutableStateOf(store.presets) }
    var history by remember { mutableStateOf(store.history) }
    var sending by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(!connection.isComplete) }
    var editingPreset by remember { mutableStateOf<Int?>(null) }  // index, or -1 for new
    var editMode by remember { mutableStateOf(false) }

    LaunchedEffect(scanMessage) {
        scanMessage?.let { snackbar.showSnackbar(it); onScanMessageShown() }
    }

    fun deliver(raw: String, clearInput: Boolean) {
        val message = if (chatMode) composeMessage(raw, channel, whisperTarget) else normalizeMultiline(raw)
        if (message.isBlank() || sending) return
        val limit = DeckClient.maxChars(chatMode)
        if (message.length > limit) {
            scope.launch { snackbar.showSnackbar("${limit}자를 넘을 수 없어요") }
            return
        }
        sending = true
        scope.launch {
            when (val result = DeckClient.send(connection, message, sendNow, chatMode)) {
                is DeckClient.Result.Ok -> {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    if (clearInput) text = ""
                    history = (listOf(raw.trim()) + history.filter { it != raw.trim() }).take(Store.MAX_HISTORY)
                    store.history = history
                    val shown = summarize(message)
                    snackbar.showSnackbar(
                        when {
                            !chatMode -> if (sendNow) "입력 + Enter: $shown" else "입력: $shown"
                            sendNow -> "전송: $shown"
                            else -> "채팅창에 입력: $shown"
                        },
                    )
                }
                is DeckClient.Result.Fail -> snackbar.showSnackbar(result.message)
            }
            sending = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Deck 입력", fontWeight = FontWeight.Bold)
                        StatusLine(connection, ping)
                    }
                },
                actions = {
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Filled.Settings, contentDescription = "연결 설정")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .imePadding()
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // ---- Chat mode
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("대화창에 입력하기", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (chatMode) "Enter로 채팅창을 열고 채널 명령어를 붙여 입력합니다"
                        else "지금 선택된 입력칸(매크로·검색 등)에 그대로 붙여넣습니다",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = chatMode, onCheckedChange = {
                    chatMode = it
                    store.chatMode = it
                    if (it) text = text.replace("\n", " ")  // chat is single-line
                })
            }

            // ---- Channel (chat mode only)
            if (chatMode) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Channel.entries.forEach { c ->
                    FilterChip(
                        selected = channel == c,
                        onClick = { channel = c; store.channel = c },
                        label = { Text(c.label) },
                    )
                }
            }
            if (chatMode && channel == Channel.WHISPER) {
                OutlinedTextField(
                    value = whisperTarget,
                    onValueChange = { whisperTarget = it; store.whisperTarget = it },
                    label = { Text("귓속말 대상 (캐릭터 이름)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // ---- Input
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = if (chatMode) it.replace("\n", " ") else it },
                    placeholder = { Text(if (chatMode) "보낼 내용" else "보낼 내용 (줄바꿈 가능)") },
                    supportingText = {
                        val preview = if (chatMode) composeMessage(text, channel, whisperTarget) else normalizeMultiline(text)
                        val limit = DeckClient.maxChars(chatMode)
                        Text(
                            when {
                                text.isBlank() && !chatMode -> "입력칸에 그대로 붙여넣기 · 줄바꿈 유지"
                                text.isBlank() -> channel.prefix.ifBlank { "채널 없음" }
                                chatMode -> "${preview.length}/$limit · $preview"
                                else -> "${preview.length}/$limit · ${lineCount(preview)}줄"
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    // Chat: the keyboard's Enter sends. Macro/search mode: Enter inserts a line break.
                    keyboardOptions = if (chatMode) KeyboardOptions(imeAction = ImeAction.Send) else KeyboardOptions.Default,
                    keyboardActions = if (chatMode) KeyboardActions(onSend = { deliver(text, clearInput = true) }) else KeyboardActions.Default,
                    maxLines = if (chatMode) 4 else 10,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                FilledIconButton(
                    onClick = { deliver(text, clearInput = true) },
                    enabled = text.isNotBlank() && !sending,
                    modifier = Modifier.size(56.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "보내기")
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (chatMode) "바로 전송" else "붙여넣은 뒤 Enter", style = MaterialTheme.typography.titleSmall)
                    Text(
                        when {
                            !chatMode && sendNow -> "붙여넣고 Enter를 누릅니다 (검색 등)"
                            !chatMode -> "붙여넣기만 합니다 (매크로 편집 등)"
                            sendNow -> "채팅창에 넣고 Enter까지 누릅니다"
                            else -> "채팅창에 넣기만 합니다 (직접 확인 후 전송)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = sendNow, onCheckedChange = { sendNow = it; store.sendNow = it })
            }

            HorizontalDivider()

            // ---- Presets
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("프리셋", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { editMode = !editMode }) { Text(if (editMode) "완료" else "편집") }
            }
            Text(
                if (editMode) "눌러서 수정·삭제·순서 변경" else "누르면 바로 보냅니다 · 길게 누르면 수정",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                presets.forEachIndexed { index, preset ->
                    PresetChip(
                        text = preset,
                        editing = editMode,
                        enabled = !sending,
                        onClick = { if (editMode) editingPreset = index else deliver(preset, clearInput = false) },
                        onLongClick = { editingPreset = index },
                    )
                }
                PresetChip(text = "+ 추가", editing = false, enabled = true, accent = true,
                    onClick = { editingPreset = -1 }, onLongClick = { editingPreset = -1 })
            }

            // ---- History
            if (history.isNotEmpty()) {
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("최근 보낸 내용", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { history = emptyList(); store.history = emptyList() }) { Text("지우기") }
                }
                history.forEach { item ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        tonalElevation = 1.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .combinedClickable(
                                onClick = { text = if (chatMode) item.replace("\n", " ") else item },
                                onLongClick = {
                                    presets = presets + item
                                    store.presets = presets
                                    scope.launch { snackbar.showSnackbar("프리셋에 추가했어요") }
                                },
                            ),
                    ) {
                        Text(summarize(item), modifier = Modifier.padding(12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(
                    "누르면 입력창에 넣기 · 길게 누르면 프리셋에 추가",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showSettings) {
        ConnectionDialog(
            initial = connection,
            ping = ping,
            onDismiss = { showSettings = false },
            onSave = { onSaveConnection(it); showSettings = false },
            onScan = { showSettings = false; onScan() },
        )
    }

    editingPreset?.let { index ->
        PresetDialog(
            initial = presets.getOrNull(index) ?: "",
            isNew = index < 0,
            canMoveLeft = index > 0,
            canMoveRight = index in 0 until presets.size - 1,
            onDismiss = { editingPreset = null },
            onSave = { value ->
                val v = value.trim()
                if (v.isNotEmpty()) {
                    presets = if (index < 0) presets + v else presets.toMutableList().also { it[index] = v }
                    store.presets = presets
                }
                editingPreset = null
            },
            onDelete = {
                presets = presets.toMutableList().also { it.removeAt(index) }
                store.presets = presets
                editingPreset = null
            },
            onMove = { delta ->
                val target = index + delta
                presets = presets.toMutableList().also { val item = it.removeAt(index); it.add(target, item) }
                store.presets = presets
                editingPreset = target
            },
        )
    }
}

@Composable
private fun StatusLine(connection: Connection, ping: DeckClient.Ping?) {
    val ok = ping?.reachable == true && ping.authorized && ping.enabled
    val color = when {
        ping == null -> Color.Gray
        ok -> Color(0xFF4CAF50)
        ping.reachable -> Color(0xFFFFA000)
        else -> Color(0xFFE53935)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(
            when {
                !connection.isComplete -> "연결 설정이 필요해요"
                ping == null -> "확인 중…"
                else -> ping.message
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PresetChip(
    text: String,
    editing: Boolean,
    enabled: Boolean,
    accent: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Surface(
        shape = shape,
        color = if (accent) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer,
        contentColor = if (accent) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier
            .clip(shape)
            .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick),
    ) {
        Text(
            if (editing) "✎ ${summarize(text)}" else summarize(text),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PresetDialog(
    initial: String,
    isNew: Boolean,
    canMoveLeft: Boolean,
    canMoveRight: Boolean,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    onDelete: () -> Unit,
    onMove: (Int) -> Unit,
) {
    var value by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "프리셋 추가" else "프리셋 수정") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text("문구") },
                    supportingText = {
                        Text("/로 시작하면 채널 없이 그대로 보냅니다 (예: /readycheck). 줄바꿈은 '대화창에 입력하기'를 끈 상태에서만 유지됩니다")
                    },
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!isNew) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { onMove(-1) }, enabled = canMoveLeft) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "앞으로")
                        }
                        IconButton(onClick = { onMove(1) }, enabled = canMoveRight) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "뒤로")
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onDelete) {
                            Icon(Icons.Filled.Delete, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("삭제")
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(value) }, enabled = value.isNotBlank()) { Text("저장") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

@Composable
private fun ConnectionDialog(
    initial: Connection,
    ping: DeckClient.Ping?,
    onDismiss: () -> Unit,
    onSave: (Connection) -> Unit,
    onScan: () -> Unit,
) {
    var host by remember { mutableStateOf(initial.host) }
    var port by remember { mutableStateOf(initial.port.toString()) }
    var token by remember { mutableStateOf(initial.token) }
    var testResult by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val current = Connection(host.trim(), port.toIntOrNull() ?: 0, token.trim().uppercase())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("스팀덱 연결") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "스팀덱 빠른 메뉴(…) → Deck Remote Input → '폰 연결 QR 보기'를 열고 스캔하세요. 폰과 스팀덱은 같은 Wi-Fi에 있어야 해요.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = onScan, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("QR 코드로 연결")
                }
                Text("또는 직접 입력", style = MaterialTheme.typography.labelMedium)
                OutlinedTextField(host, { host = it }, label = { Text("스팀덱 IP (예: 192.168.0.23)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, label = { Text("포트") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(token, { token = it.uppercase().take(16) }, label = { Text("연결 코드") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        testResult = "확인 중…"
                        scope.launch { testResult = DeckClient.ping(current).message }
                    }) { Text("연결 테스트") }
                    Text(testResult ?: ping?.message.orEmpty(), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(current) }, enabled = current.isComplete) { Text("저장") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}

/** Normalizes line endings and trailing spaces; keeps line breaks (macro/search mode). */
private fun normalizeMultiline(raw: String): String =
    raw.replace("\r\n", "\n").replace('\r', '\n').lines().joinToString("\n") { it.trimEnd() }.trim()

private fun lineCount(s: String): Int = s.count { it == '\n' } + 1

/** One-line label for multi-line text: first line plus the number of lines. */
private fun summarize(s: String): String {
    val t = s.trim()
    val n = lineCount(t)
    return if (n <= 1) t else "${t.substringBefore('\n').trimEnd()} … (${n}줄)"
}
