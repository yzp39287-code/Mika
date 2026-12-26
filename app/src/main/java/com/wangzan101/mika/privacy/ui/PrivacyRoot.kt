package com.wangzan101.mika.privacy.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import com.wangzan101.mika.privacy.failureReason
import com.wangzan101.mika.privacy.privacyFailure
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.privacy.PrivacyAuthResult
import com.wangzan101.mika.privacy.PrivacyChatTurn
import com.wangzan101.mika.privacy.PrivacyController
import com.wangzan101.mika.privacy.PrivacyKdf
import com.wangzan101.mika.privacy.PrivacyModelBinding
import com.wangzan101.mika.privacy.PrivacyModelClient
import com.wangzan101.mika.privacy.PrivacyModelMode
import com.wangzan101.mika.privacy.PrivacyModelPolicy
import com.wangzan101.mika.privacy.PrivacyModelProtocol
import com.wangzan101.mika.privacy.PrivacyModelStore
import com.wangzan101.mika.privacy.PrivacySession
import com.wangzan101.mika.privacy.PrivacyVault
import com.wangzan101.mika.privacy.PrivacyConversation
import com.wangzan101.mika.privacy.PrivacyMessage
import com.wangzan101.mika.ui.components.BarIconButton
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.MikaTextField
import com.wangzan101.mika.ui.components.SegmentedControl
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 隐私对话 UI 的状态机(仅内存;上锁/退出即清)。 */
private sealed interface PrivacyStage {
    data object Loading : PrivacyStage
    data object Setup : PrivacyStage
    data object Locked : PrivacyStage
    data object Unavailable : PrivacyStage
    data object Home : PrivacyStage
    data object Settings : PrivacyStage
    data class Chat(val conversationId: String) : PrivacyStage
}

private data class PrivacyHome(val chats: List<PrivacyConversation>, val binding: PrivacyModelBinding?)

private fun secondsCeil(ms: Long): Int = ((ms.coerceAtLeast(0L) + 999L) / 1000L).coerceAtLeast(1L).toInt()

/**
 * 隐私对话根界面(独立 Activity 内,不进主界面 Compose 树):
 * 上锁时替换整个子树,取消旧请求并丢弃草稿,新界面从 Loading 开始。
 * 解锁/设密/改密走 [PrivacyController];内容只在解锁后的 SQLCipher DB 与内存里。
 */
@Composable
fun PrivacyRoot(lockEpoch: Int, onLeavePrivacy: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val controller = remember { PrivacyController(context) }
    key(lockEpoch) { PrivacyContent(controller, onLeavePrivacy) }
}

@Composable
private fun PrivacyContent(controller: PrivacyController, onLeavePrivacy: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val modelStore = remember { PrivacyModelStore(controller) }
    val modelClient = remember { PrivacyModelClient() }
    val c = MikaTheme.colors

    var stage by remember { mutableStateOf<PrivacyStage>(PrivacyStage.Loading) }
    var busy by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }

    var conversations by remember { mutableStateOf<List<PrivacyConversation>>(emptyList()) }
    var activeId by remember { mutableStateOf<String?>(null) }
    var messages by remember { mutableStateOf<List<PrivacyMessage>>(emptyList()) }
    var chatTitle by remember { mutableStateOf("") }
    var input by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var sendJob by remember { mutableStateOf<Job?>(null) }
    var modelError by remember { mutableStateOf<String?>(null) }
    var binding by remember { mutableStateOf<PrivacyModelBinding?>(null) }

    var formMode by remember { mutableStateOf(PrivacyModelMode.LocalOllama) }
    var formBase by remember { mutableStateOf(PrivacyModelPolicy.DEFAULT_LOCAL_BASE) }
    var formModel by remember { mutableStateOf("") }
    var formKey by remember { mutableStateOf("") }
    var formEffort by remember { mutableStateOf("") }
    var formAck by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf<String?>(null) }

    var confirmReset by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<String?>(null) }

    /** 上锁/退出:取消请求、关 DB、清 DEK、清所有敏感内存状态。 */
    fun dropSensitiveState() {
        sendJob?.cancel()
        sendJob = null
        sending = false
        PrivacyVault.close()
        PrivacySession.deactivate()
        conversations = emptyList()
        activeId = null
        messages = emptyList()
        chatTitle = ""
        input = ""
        binding = null
        password = ""
        confirm = ""
        modelError = null
        authError = null
        busy = false
        formKey = ""
        formAck = false
        formError = null
        confirmReset = false
        confirmLeave = false
        confirmDelete = null
    }

    fun errorCopy(code: String): String = when (code) {
        "model_missing" -> tr(R.string.privacy_need_model)
        "cloud_ack_required" -> tr(R.string.privacy_error_cloud_ack)
        "locked" -> tr(R.string.privacy_error_unavailable)
        else -> tr(R.string.privacy_error_model, code)
    }

    fun showUnavailable(code: String) {
        val title = when (code) {
            "key_unavailable" -> R.string.privacy_key_unavailable_title
            "data_corrupt" -> R.string.privacy_corrupt
            "state_unwritable" -> R.string.privacy_write_failed
            "state_read_failed" -> R.string.privacy_read_failed
            else -> R.string.privacy_open_failed
        }
        authError = tr(title) + " ($code)"
        stage = PrivacyStage.Unavailable
    }

    LaunchedEffect(Unit) {
        val status = withContext(Dispatchers.IO) { controller.status() }
        when {
            status.unavailable -> showUnavailable(status.reason ?: "state_read_failed")
            !status.initialized -> stage = PrivacyStage.Setup
            else -> {
                stage = PrivacyStage.Locked
                if (status.remainingMs > 0) authError = tr(R.string.privacy_locked_out, secondsCeil(status.remainingMs))
            }
        }
    }

    fun submit(setup: Boolean) {
        if (busy || confirmReset || stage != (if (setup) PrivacyStage.Setup else PrivacyStage.Locked)) return
        if (setup && password.length < PrivacyController.MIN_PASSWORD_LENGTH) {
            authError = tr(R.string.privacy_too_short)
            return
        }
        if (setup && password != confirm) {
            authError = tr(R.string.privacy_mismatch)
            return
        }
        if (password.isEmpty()) return
        busy = true
        authError = null
        focus.clearFocus()
        val generation = PrivacySession.generation
        scope.launch {
            val chars = password.toCharArray()
            try {
                val (result, loaded) = withContext<Pair<PrivacyAuthResult, PrivacyHome?>>(Dispatchers.IO) {
                    val auth = try {
                        if (setup) controller.setup(chars, generation) else controller.unlock(chars, generation)
                    } finally {
                        PrivacyKdf.wipe(chars)
                    }
                    if (auth !is PrivacyAuthResult.Unlocked) return@withContext auth to null
                    try {
                        val db = PrivacyVault.open(context, auth.dek, generation)
                        auth to PrivacyHome(db.conversations(), modelStore.load(auth.dek))
                    } finally {
                        PrivacyKdf.wipe(auth.dek)
                    }
                }
                if (generation != PrivacySession.generation) return@launch
                password = ""
                confirm = ""
                when (result) {
                    is PrivacyAuthResult.Unlocked -> {
                        val home = checkNotNull(loaded)
                        conversations = home.chats
                        binding = home.binding
                        stage = PrivacyStage.Home
                        android.util.Log.i("MikaPrivacy", "vault_ready")
                    }
                    is PrivacyAuthResult.WrongPassword -> {
                        authError = if (result.remainingMs > 0) {
                            tr(R.string.privacy_wrong_password) + " · " + tr(R.string.privacy_locked_out, secondsCeil(result.remainingMs))
                        } else tr(R.string.privacy_attempts_left, result.attemptsLeft)
                    }
                    is PrivacyAuthResult.LockedOut -> authError = tr(R.string.privacy_locked_out, secondsCeil(result.remainingMs))
                    PrivacyAuthResult.NeedsSetup -> {
                        stage = PrivacyStage.Setup
                        authError = tr(R.string.privacy_needs_setup)
                    }
                    PrivacyAuthResult.AlreadyConfigured -> {
                        stage = PrivacyStage.Locked
                        authError = tr(R.string.privacy_already_set)
                    }
                    PrivacyAuthResult.PasswordTooShort -> authError = tr(R.string.privacy_too_short)
                    is PrivacyAuthResult.Unavailable -> showUnavailable(result.reason)
                }
            } catch (e: Exception) {
                val code = failureReason(e, "db_open_failed")
                privacyFailure(code, e)
                if (generation != PrivacySession.generation) return@launch
                dropSensitiveState()
                showUnavailable(code)
            } finally {
                PrivacyKdf.wipe(chars)
                busy = false
            }
        }
    }

    fun doReset() {
        if (busy) return
        confirmReset = false
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { controller.reset(context) }
                dropSensitiveState()
                stage = PrivacyStage.Setup
            } catch (e: Exception) {
                privacyFailure("reset_failed", e)
                dropSensitiveState()
                showUnavailable("state_unwritable")
            }
        }
    }

    fun openSettingsForm() {
        val b = binding
        formMode = b?.mode ?: PrivacyModelMode.LocalOllama
        formBase = b?.baseUrl ?: PrivacyModelPolicy.DEFAULT_LOCAL_BASE
        formModel = b?.model.orEmpty()
        formKey = b?.apiKey.orEmpty()
        formEffort = b?.reasoningEffort.orEmpty()
        formAck = b != null && b.mode == PrivacyModelMode.Cloud &&
            b.cloudAckFingerprint == PrivacyModelPolicy.ackFingerprint(b)
        formError = null
        stage = PrivacyStage.Settings
    }

    fun switchMode(mode: PrivacyModelMode) {
        if (formMode == mode) return
        formMode = mode
        if (mode == PrivacyModelMode.Cloud && (formBase.isBlank() || formBase == PrivacyModelPolicy.DEFAULT_LOCAL_BASE)) {
            formBase = PrivacyModelPolicy.OPEN_KODO_BASE
        }
        if (mode == PrivacyModelMode.LocalOllama && formBase == PrivacyModelPolicy.OPEN_KODO_BASE) {
            formBase = PrivacyModelPolicy.DEFAULT_LOCAL_BASE
        }
        formError = null
    }

    fun saveSettingsForm() {
        val base = PrivacyModelBinding(
            mode = formMode,
            protocol = PrivacyModelProtocol.ChatCompletions,
            baseUrl = formBase.trim(),
            model = formModel.trim(),
            apiKey = formKey.trim().ifEmpty { null },
            reasoningEffort = formEffort.trim().ifEmpty { null },
        )
        val acked = base.copy(
            cloudAckFingerprint = if (formMode == PrivacyModelMode.Cloud && formAck) PrivacyModelPolicy.ackFingerprint(base) else null,
            cloudAckAtMs = if (formMode == PrivacyModelMode.Cloud && formAck) System.currentTimeMillis() else null,
        )
        val problem = PrivacyModelPolicy.validate(acked)
        if (problem != null) {
            formError = problem
            return
        }
        val dek = PrivacySession.dekCopy()
        if (dek == null) {
            formError = "locked"
            return
        }
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                try {
                    modelStore.save(acked, dek)
                } catch (e: Exception) {
                    privacyFailure("binding_save", e)
                    false
                } finally {
                    PrivacyKdf.wipe(dek)
                }
            }
            if (saved) {
                binding = acked
                formError = null
                modelError = null
                stage = PrivacyStage.Home
            } else {
                formError = tr(R.string.privacy_save_failed)
            }
        }
    }

    fun backToHome() {
        stage = PrivacyStage.Home
        modelError = null
        scope.launch {
            val list = withContext(Dispatchers.IO) {
                runCatching { PrivacyVault.current()?.conversations() }.getOrNull()
            }
            if (list != null) conversations = list
        }
    }

    fun openConversation(id: String) {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val db = PrivacyVault.current()
                    db?.messages(id).orEmpty() to conversations.firstOrNull { it.id == id }
                }.getOrNull()
            } ?: return@launch
            activeId = id
            messages = loaded.first
            chatTitle = loaded.second?.title ?: tr(R.string.privacy_title)
            input = ""
            modelError = null
            stage = PrivacyStage.Chat(id)
        }
    }

    fun newConversation() {
        scope.launch {
            val created = withContext(Dispatchers.IO) {
                runCatching { PrivacyVault.current()?.createConversation(System.currentTimeMillis()) }.getOrNull()
            } ?: return@launch
            conversations = listOf(created) + conversations
            activeId = created.id
            messages = emptyList()
            chatTitle = created.title
            input = ""
            modelError = null
            stage = PrivacyStage.Chat(created.id)
        }
    }

    fun deleteConversation(id: String) {
        confirmDelete = null
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { PrivacyVault.current()?.deleteConversation(id) } }
            conversations = conversations.filterNot { it.id == id }
            if (activeId == id) {
                activeId = null
                messages = emptyList()
                chatTitle = ""
                stage = PrivacyStage.Home
            }
        }
    }

    fun send() {
        val text = input.trim()
        val id = activeId ?: return
        if (text.isEmpty() || sending) return
        val currentBinding = binding
        if (currentBinding == null) {
            modelError = tr(R.string.privacy_need_model)
            return
        }
        val problem = PrivacyModelPolicy.validate(currentBinding)
        if (problem != null) {
            modelError = errorCopy(problem)
            return
        }
        val db = PrivacyVault.current() ?: return
        val before = messages
        val userTurn = PrivacyMessage(0L, id, "user", text, null, System.currentTimeMillis(), "done")
        messages = before + userTurn
        input = ""
        modelError = null
        sending = true
        sendJob?.cancel()
        sendJob = scope.launch {
            val savedUserId = withContext(Dispatchers.IO) {
                runCatching { db.appendMessage(id, "user", text, userTurn.createdAtMs) }.getOrNull()
            }
            if (!isActive) return@launch
            if (savedUserId == null) {
                sending = false
                modelError = tr(R.string.privacy_save_failed)
                return@launch
            }
            val history = (before + userTurn.copy(id = savedUserId)).map { PrivacyChatTurn(it.role, it.content) }
            val reply = runCatching { modelClient.complete(currentBinding, history) }
            if (!isActive) return@launch
            val answer = reply.getOrNull()
            if (answer == null) {
                sending = false
                val code = (reply.exceptionOrNull() as? com.wangzan101.mika.privacy.PrivacyModelException)?.code ?: "error"
                modelError = tr(R.string.privacy_error_model, code)
                return@launch
            }
            val replyAt = System.currentTimeMillis()
            val savedAssistantId = withContext(Dispatchers.IO) {
                runCatching { db.appendMessage(id, "assistant", answer, replyAt) }.getOrNull()
            }
            if (!isActive) return@launch
            sending = false
            messages = messages + PrivacyMessage(savedAssistantId ?: -1L, id, "assistant", answer, null, replyAt, if (savedAssistantId == null) "unsaved" else "done")
            // 首条用户消息的本地标题(不调全局模型)
            val list = withContext(Dispatchers.IO) { runCatching { PrivacyVault.current()?.conversations() }.getOrNull() }
            if (isActive && list != null) {
                conversations = list
                chatTitle = list.firstOrNull { it.id == id }?.title ?: chatTitle
            }
        }
    }

    when (stage) {
        PrivacyStage.Loading -> PrivacyFrame {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(28.dp), color = c.accent)
            }
        }

        PrivacyStage.Setup -> PrivacyFrame(scrollable = true) {
            Spacer(Modifier.height(36.dp))
            Text(tr(R.string.privacy_setup_title), style = MikaType.Title, color = c.ink)
            Spacer(Modifier.height(8.dp))
            Text(tr(R.string.privacy_setup_sub), style = MikaType.Caption, color = c.ink3)
            Spacer(Modifier.height(20.dp))
            MikaTextField(
                value = password,
                onValueChange = { if (!busy) password = it.take(128) },
                modifier = Modifier.fillMaxWidth().testTag("privacy-setup-password"),
                enabled = !busy,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                label = { Text(tr(R.string.privacy_password)) },
                singleLine = true,
                secret = true,
            )
            Spacer(Modifier.height(10.dp))
            MikaTextField(
                value = confirm,
                onValueChange = { if (!busy) confirm = it.take(128) },
                modifier = Modifier.fillMaxWidth().testTag("privacy-setup-confirm"),
                enabled = !busy,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit(true) }),
                label = { Text(tr(R.string.privacy_confirm)) },
                singleLine = true,
                secret = true,
            )
            if (busy) CircularProgressIndicator(Modifier.size(24.dp), color = c.accent)
            authError?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, Modifier.testTag("privacy-auth-error"), style = MikaType.Caption, color = c.bad)
            }
            Spacer(Modifier.height(16.dp))
            MikaButton(text = tr(R.string.privacy_set), onClick = { submit(true) }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(48.dp).testTag("privacy-setup-submit"))
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onLeavePrivacy) { Text(tr(R.string.privacy_leave)) }
        }

        PrivacyStage.Locked -> PrivacyFrame(scrollable = true) {
            Spacer(Modifier.height(110.dp))
            Text(tr(R.string.privacy_locked_title), style = MikaType.Title, color = c.ink)
            Spacer(Modifier.height(16.dp))
            MikaTextField(
                value = password,
                onValueChange = { if (!busy) password = it.take(128) },
                modifier = Modifier.fillMaxWidth().testTag("privacy-unlock-password"),
                enabled = !busy,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit(false) }),
                label = { Text(tr(R.string.privacy_password)) },
                singleLine = true,
                secret = true,
            )
            if (busy) CircularProgressIndicator(Modifier.size(24.dp), color = c.accent)
            authError?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, Modifier.testTag("privacy-auth-error"), style = MikaType.Caption, color = c.bad)
            }
            Spacer(Modifier.height(16.dp))
            MikaButton(text = tr(R.string.privacy_unlock), onClick = { submit(false) }, enabled = !busy && password.isNotEmpty(), modifier = Modifier.fillMaxWidth().height(48.dp).testTag("privacy-unlock-submit"))
            Spacer(Modifier.height(8.dp))
            TextButton(enabled = !busy, onClick = { confirmReset = true }) {
                Text(tr(R.string.privacy_reset), color = c.bad)
            }
            TextButton(onClick = onLeavePrivacy) { Text(tr(R.string.privacy_leave)) }
        }

        PrivacyStage.Unavailable -> PrivacyFrame(scrollable = true) {
            Spacer(Modifier.height(72.dp))
            Text(authError.orEmpty(), Modifier.testTag("privacy-auth-error"), style = MikaType.Title, color = c.bad)
            Spacer(Modifier.height(8.dp))
            Text(tr(R.string.privacy_retry_hint), style = MikaType.Caption, color = c.ink2)
            Spacer(Modifier.height(20.dp))
            MikaButton(text = tr(R.string.privacy_reset), enabled = !busy, onClick = { confirmReset = true }, modifier = Modifier.fillMaxWidth().height(48.dp))
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onLeavePrivacy) { Text(tr(R.string.privacy_leave)) }
        }

        PrivacyStage.Home -> PrivacyFrame {
            PrivacyHeader(tr(R.string.privacy_title)) {
                TextButton(onClick = { openSettingsForm() }, modifier = Modifier.testTag("privacy-open-model")) {
                    Text(tr(R.string.privacy_settings))
                }
                TextButton(onClick = { confirmLeave = true }) { Text(tr(R.string.privacy_leave)) }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr(R.string.privacy_chats), Modifier.weight(1f), style = MikaType.Label, color = c.ink3)
                MikaButton(text = tr(R.string.privacy_new_chat), onClick = { newConversation() }, modifier = Modifier.testTag("privacy-new-chat"))
            }
            if (conversations.isEmpty()) {
                Spacer(Modifier.height(28.dp))
                Text(tr(R.string.privacy_empty), style = MikaType.Caption, color = c.ink3)
            } else {
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(conversations, key = { it.id }) { conv ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                .clickable { openConversation(conv.id) }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                conv.title,
                                Modifier.weight(1f),
                                style = MikaType.Body,
                                color = c.ink,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            TextButton(
                                onClick = { confirmDelete = conv.id },
                                modifier = Modifier.testTag("privacy-delete-${conv.id}"),
                            ) {
                                Text(tr(R.string.privacy_delete), style = MikaType.Caption, color = c.ink3)
                            }
                        }
                        HorizontalDivider(color = c.hair)
                    }
                }
            }
        }

        PrivacyStage.Settings -> PrivacyFrame {
            PrivacyHeader(tr(R.string.privacy_settings), onBack = { backToHome() })
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(tr(R.string.privacy_mode_title), style = MikaType.Label, color = c.ink3)
                Spacer(Modifier.height(8.dp))
                // 本地 Ollama / 显式云端:两段式选择,克制不堆按钮;云端才展开 Key 与中转/确认说明
                SegmentedControl(
                    options = listOf(tr(R.string.privacy_mode_local), tr(R.string.privacy_mode_cloud)),
                    selected = if (formMode == PrivacyModelMode.LocalOllama) 0 else 1,
                    onSelect = { if (it == 0) switchMode(PrivacyModelMode.LocalOllama) else switchMode(PrivacyModelMode.Cloud) },
                    tags = listOf("privacy-mode-local", "privacy-mode-cloud"),
                )
                Spacer(Modifier.height(12.dp))
                MikaTextField(
                    value = formBase,
                    onValueChange = { formBase = it.take(300) },
                    modifier = Modifier.fillMaxWidth().testTag("privacy-base-url"),
                    label = { Text(tr(R.string.privacy_base_url)) },
                    singleLine = true,
                )
                Spacer(Modifier.height(8.dp))
                MikaTextField(
                    value = formModel,
                    onValueChange = { formModel = it.take(120) },
                    modifier = Modifier.fillMaxWidth().testTag("privacy-model"),
                    label = { Text(tr(R.string.privacy_model)) },
                    singleLine = true,
                )
                if (formMode == PrivacyModelMode.Cloud) {
                    Spacer(Modifier.height(8.dp))
                    MikaTextField(
                        value = formKey,
                        onValueChange = { formKey = it.take(300) },
                        modifier = Modifier.fillMaxWidth().testTag("privacy-api-key"),
                        label = { Text(tr(R.string.privacy_api_key)) },
                        singleLine = true,
                        secret = true,
                    )
                }
                Spacer(Modifier.height(8.dp))
                MikaTextField(
                    value = formEffort,
                    onValueChange = { formEffort = it.take(20) },
                    modifier = Modifier.fillMaxWidth().testTag("privacy-reasoning"),
                    label = { Text(tr(R.string.privacy_reasoning)) },
                    singleLine = true,
                )
                if (formMode == PrivacyModelMode.LocalOllama) {
                    Spacer(Modifier.height(8.dp))
                    Text(tr(R.string.privacy_local_hint), style = MikaType.Hint, color = c.ink3)
                } else {
                    val relay = runCatching {
                        PrivacyModelPolicy.isRelayHost(PrivacyModelBinding(baseUrl = formBase, mode = PrivacyModelMode.Cloud))
                    }.getOrDefault(false)
                    if (relay) {
                        Spacer(Modifier.height(8.dp))
                        Text(tr(R.string.privacy_cloud_relay_warning), style = MikaType.Caption, color = c.warn)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(14.dp)).background(c.fill)
                            .clickable { formAck = !formAck }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            tr(R.string.privacy_cloud_ack),
                            Modifier.weight(1f),
                            style = MikaType.Caption, color = c.ink2,
                        )
                        MikaSwitch(checked = formAck, onCheckedChange = { formAck = it })
                    }
                }
                formError?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(errorCopy(it), Modifier.testTag("privacy-model-error"), style = MikaType.Caption, color = c.bad)
                }
                Spacer(Modifier.height(16.dp))
                MikaButton(text = tr(R.string.privacy_save), onClick = { saveSettingsForm() }, modifier = Modifier.fillMaxWidth().height(48.dp).testTag("privacy-model-save"))
                Spacer(Modifier.height(24.dp))
            }
        }

        is PrivacyStage.Chat -> PrivacyFrame {
            PrivacyHeader(
                chatTitle.ifBlank { tr(R.string.privacy_title) },
                onBack = { backToHome() },
            ) {
                TextButton(onClick = { openSettingsForm() }) { Text(tr(R.string.privacy_settings)) }
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(messages) { msg ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = if (msg.role == "user") Arrangement.End else Arrangement.Start,
                    ) {
                        Text(
                            msg.content,
                            Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(14.dp))
                                .background(if (msg.role == "user") c.accent.copy(alpha = 0.14f) else c.fill)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            style = MikaType.Body,
                            color = c.ink,
                        )
                    }
                }
                if (sending) {
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                            Text(tr(R.string.privacy_thinking), style = MikaType.Caption, color = c.ink3)
                        }
                    }
                }
            }
            modelError?.let {
                Text(
                    errorCopy(it),
                    Modifier.padding(vertical = 4.dp).testTag("privacy-model-error"),
                    style = MikaType.Caption,
                    color = c.bad,
                )
            }
            if (binding == null) {
                Text(tr(R.string.privacy_need_model), Modifier.padding(bottom = 4.dp), style = MikaType.Caption, color = c.ink3)
            }
            Row(
                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                MikaTextField(
                    value = input,
                    onValueChange = { input = it.take(4000) },
                    modifier = Modifier.weight(1f).testTag("privacy-input"),
                    placeholder = { Text(tr(R.string.privacy_input_hint)) },
                    maxLines = 4,
                )
                Spacer(Modifier.width(8.dp))
                MikaButton(text = tr(R.string.privacy_send), onClick = { send() }, enabled = !sending && input.isNotBlank(), modifier = Modifier.height(48.dp).testTag("privacy-send"))
            }
        }
    }

    LaunchedEffect(confirmReset, confirmLeave, confirmDelete) {
        val dialog = when {
            confirmReset -> "reset"
            confirmLeave -> "leave"
            confirmDelete != null -> "delete"
            else -> return@LaunchedEffect
        }
        android.util.Log.i("MikaPrivacy", "dialog=$dialog")
    }
    if (confirmReset) {
        MikaDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text(tr(R.string.privacy_reset_confirm_title)) },
            text = { Text(tr(R.string.privacy_reset_confirm_body)) },
            confirmButton = {
                TextButton(onClick = { doReset() }) { Text(tr(R.string.privacy_confirm_action), color = c.bad) }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text(tr(R.string.privacy_cancel)) } },
        )
    }
    if (confirmLeave) {
        MikaDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(tr(R.string.privacy_leave_confirm_title)) },
            text = { Text(tr(R.string.privacy_leave_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmLeave = false
                    dropSensitiveState()
                    onLeavePrivacy()
                }) { Text(tr(R.string.privacy_confirm_action)) }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text(tr(R.string.privacy_cancel)) } },
        )
    }
    confirmDelete?.let { id ->
        MikaDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(tr(R.string.privacy_delete)) },
            text = { Text(tr(R.string.privacy_reset_confirm_body)) },
            confirmButton = {
                TextButton(onClick = { deleteConversation(id) }) { Text(tr(R.string.privacy_confirm_action), color = c.bad) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(tr(R.string.privacy_cancel)) } },
        )
    }
}

@Composable
private fun PrivacyFrame(scrollable: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val c = MikaTheme.colors
    // 手机占满,平板/折叠屏限制在 720dp 内并居中,避免一行文字被拉得过长
    Box(Modifier.fillMaxSize().background(c.bg), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.fillMaxSize().widthIn(max = 720.dp)
                .statusBarsPadding().navigationBarsPadding().imePadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier),
            content = content,
        )
    }
}

@Composable
private fun PrivacyHeader(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    val c = MikaTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            BarIconButton(
                icon = MikaIcons.Back,
                label = tr(R.string.privacy_back),
                onClick = onBack,
                tint = c.ink,
                modifier = Modifier.testTag("privacy-back"),
            )
        }
        Text(
            title,
            Modifier.weight(1f).padding(horizontal = 4.dp),
            style = MikaType.Title,
            color = c.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        actions()
    }
}
