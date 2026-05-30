package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.ChatMessage
import com.example.data.InterviewSession
import com.example.data.KnowledgeBaseItem
import com.example.ui.theme.MyApplicationTheme
import java.util.*

class MainActivity :ComponentActivity() {
    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private lateinit var chatViewModel: ChatViewModel

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted: Boolean ->
        if (isGranted) {
            Toast.makeText(this,"Microphone authorized!", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this,"Microphone authorization is required for voice inputs.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Verify if speech recognition is available
        val isSrAvailable = SpeechRecognizer.isRecognitionAvailable(this)
        if (!isSrAvailable) {
            Toast.makeText(this,"System-level Speech Identification service not found inside target device.", Toast.LENGTH_LONG).show()
        } else {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
        }

        // Initialize local fast synthesis TTS Engine
        textToSpeech = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                textToSpeech?.language = Locale.US
                textToSpeech?.setSpeechRate(1.10f) // Slightly accelerated for snappy conversations
            }
        }

        setContent {
            MyApplicationTheme(darkTheme = true) {
                chatViewModel = viewModel()
                MainLandscapeSandbox(
                    viewModel = chatViewModel,
                    onStartListening = { startSpeechCapture() },
                    onStopListening = { endSpeechCapture() },
                    onSpeakOut = { text -> executeVoiceSynthesis(text) },
                    onStopSpeaking = { textToSpeech?.stop(); chatViewModel.setAiSpeaking(false) },
                    onRequestPermission = {
                        requestPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                )
            }
        }
    }

    private fun startSpeechCapture() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }

        // Interrupt any playing TTS responses
        textToSpeech?.stop()
        chatViewModel.setAiSpeaking(false)

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

        try {
            speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    chatViewModel.setListening(true)
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {
                    chatViewModel.setMicVolume(rmsdB)
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    chatViewModel.setListening(false)
                }

                override fun onError(error: Int) {
                    chatViewModel.setListening(false)
                    val hint = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH -> "No speech recognized. Tap mic to re-attempt."
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Speech timed out. Please tap mic and talk again."
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "System service busy. Try again shortly."
                        else -> "Speech recognition issue ($error)."
                    }
                    Toast.makeText(this@MainActivity, hint, Toast.LENGTH_SHORT).show()
                }

                override fun onResults(results: Bundle?) {
                    chatViewModel.setListening(false)
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val spokenText = matches?.firstOrNull() ?: ""
                    if (spokenText.isNotBlank()) {
                        chatViewModel.processSentence(spokenText) { speakText ->
                            executeVoiceSynthesis(speakText)
                        }
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val partialText = matches?.firstOrNull() ?: ""
                    chatViewModel.setPartialTranscript(partialText)
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            chatViewModel.setListening(false)
            Toast.makeText(this,"Failed to initiate microphone listeners.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun endSpeechCapture() {
        speechRecognizer?.stopListening()
        chatViewModel.setListening(false)
    }

    private fun executeVoiceSynthesis(text: String) {
        if (textToSpeech == null) return
        chatViewModel.setAiSpeaking(true)

        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "fast_voice_ai")
        }

        textToSpeech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                chatViewModel.setAiSpeaking(true)
            }

            override fun onDone(utteranceId: String?) {
                chatViewModel.setAiSpeaking(false)
            }

            override fun onError(utteranceId: String?) {
                chatViewModel.setAiSpeaking(false)
            }
        })

        textToSpeech?.speak(text, TextToSpeech.QUEUE_FLUSH, params, "fast_voice_ai")
    }

    override fun onDestroy() {
        speechRecognizer?.destroy()
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        super.onDestroy()
    }
}

// Visual Palette definition - Geometric Balance Custom Theme
val SpaceDarkBg = Color(0xFFF7FBF1)       // light olive green background
val SurfaceDark = Color(0xFFFFFFFF)       // clean white card surfaces
val BorderDark = Color(0xFFDDE5D6)        // delicate sage/grey border
val AccentCyan = Color(0xFF386B1F)        // primary active forest green
val AccentTeal = Color(0xFF539032)        // secondary decorative light green
val AccentPurple = Color(0xFF1E520A)      // focus state deep green
val TextSecondary = Color(0xFF43493E)     // readable charcoal sage
val UserBubbleBg = Color(0xFFEDF3E8)      // soft warm light-green bubble for speech
val AppTextPrimary = Color(0xFF191C19)    // main text color (charcoal green)


@Composable
fun MainLandscapeSandbox(
    viewModel: ChatViewModel,
    onStartListening: () -> Unit,
    onStopListening: () -> Unit,
    onSpeakOut: (String) -> Unit,
    onStopSpeaking: () -> Unit,
    onRequestPermission: () -> Unit
) {
    val context = LocalContext.current
    val hasMicPermission = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

    // Track active Tab for Left Control column
    var activeLeftTab by remember { mutableStateOf("assets") } // "assets" or "interview"

    // Dialog triggering states
    var showAddAssetDialog by remember { mutableStateOf(false) }
    var showCreateInterviewDialog by remember { mutableStateOf(false) }

    // Observers
    val isListenMode by viewModel.isListening.collectAsStateWithLifecycle()
    val isThinking by viewModel.isAiThinking.collectAsStateWithLifecycle()
    val isSpeaking by viewModel.isAiSpeaking.collectAsStateWithLifecycle()
    val volumeLevel by viewModel.micVolume.collectAsStateWithLifecycle()
    val statusMsg by viewModel.statusMessage.collectAsStateWithLifecycle()

    val knowledgeBaseItems by viewModel.allKnowledgeItems.collectAsStateWithLifecycle()
    val interviewSessions by viewModel.allSessions.collectAsStateWithLifecycle()
    val activeMessagesList by viewModel.activeMessages.collectAsStateWithLifecycle()
    val activeSessionId by viewModel.currentSessionId.collectAsStateWithLifecycle()
    val isVoiceToVoice by viewModel.isVoiceToVoice.collectAsStateWithLifecycle()
    val partialTranscriptText by viewModel.partialTranscript.collectAsStateWithLifecycle()

    val activeSession = interviewSessions.find { it.id == activeSessionId }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("app_main_scaffold"),
        contentWindowInsets = WindowInsets.safeDrawing
    ) { contentPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(SpaceDarkBg)
                .padding(contentPadding)
                .padding(12.dp)
        ) {
            // ================== LEFT CONTROL COLUMN (Weight = 0.35) ==================
            Column(
                modifier = Modifier
                    .weight(0.35f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(16.dp))
                    .background(SurfaceDark)
                    .border(1.dp, BorderDark, RoundedCornerShape(16.dp))
                    .padding(12.dp)
            ) {
                // Main Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "VOICE COMPANION",
                            style = MaterialTheme.typography.labelSmall,
                            color = AccentCyan,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp
                        )
                        Text(
                            text = "Control Deck",
                            style = MaterialTheme.typography.titleMedium,
                            color = AppTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    // Speed Badge indicator
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(AccentCyan.copy(alpha = 0.08f))
                            .border(1.dp, BorderDark, RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "<500ms Latency Mode",
                            fontSize = 10.sp,
                            color = AccentCyan,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Mode switch widget: VV vs VT
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(UserBubbleBg)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Button(
                        onClick = { viewModel.setVoiceMode(true) },
                        modifier = Modifier.weight(1f).testTag("select_vv_mode"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isVoiceToVoice) AccentCyan else Color.Transparent,
                            contentColor = if (isVoiceToVoice) Color.White else TextSecondary
                        ),
                        contentPadding = PaddingValues(vertical = 8.dp),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.VolumeUp, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Voice Reply (VV)", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = { viewModel.setVoiceMode(false); onStopSpeaking() },
                        modifier = Modifier.weight(1f).testTag("select_vt_mode"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (!isVoiceToVoice) AccentCyan else Color.Transparent,
                            contentColor = if (!isVoiceToVoice) Color.White else TextSecondary
                        ),
                        contentPadding = PaddingValues(vertical = 8.dp),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.VolumeOff, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Text Reply (VT)", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Selector Tabs: Assets vs Mock Interview
                Row(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { activeLeftTab = "assets" }
                            .padding(vertical = 8.dp)
                            .testTag("tab_assets_heading"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Knowledge Base",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = if (activeLeftTab == "assets") AccentCyan else TextSecondary
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { activeLeftTab = "interview" }
                            .padding(vertical = 8.dp)
                            .testTag("tab_interview_heading"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Mock Interview",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = if (activeLeftTab == "interview") AccentCyan else TextSecondary
                        )
                    }
                }

                // Small Underline Indicator bar
                Row(modifier = Modifier.fillMaxWidth().height(2.dp).background(BorderDark)) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .weight(1f)
                            .background(if (activeLeftTab == "assets") AccentCyan else Color.Transparent)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .weight(1f)
                            .background(if (activeLeftTab == "interview") AccentCyan else Color.Transparent)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Content Panel (Active Tab responsive)
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (activeLeftTab == "assets") {
                        // KNOWLEDGE BASE (Resumes and JDs)
                        Column(modifier = Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Resume & Job Portal Hub",
                                    fontSize = 12.sp,
                                    color = TextSecondary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                TextButton(
                                    onClick = { showAddAssetDialog = true },
                                    modifier = Modifier.testTag("onboard_asset_btn"),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text("Add File", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }

                            if (knowledgeBaseItems.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .border(1.dp, BorderDark, RoundedCornerShape(8.dp))
                                        .padding(16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Icon(Icons.Default.Description, contentDescription = null, tint = BorderDark, modifier = Modifier.size(40.dp))
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            "Knowledge Base is empty.\nUpload resumes or target JDs to context-enable chatbot.",
                                            fontSize = 11.sp,
                                            color = TextSecondary,
                                            textAlign = TextAlign.Center,
                                            lineHeight = 16.sp
                                        )
                                    }
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    items(knowledgeBaseItems) { item ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (item.isActive) UserBubbleBg else SpaceDarkBg)
                                                .border(
                                                    1.dp,
                                                    if (item.isActive) AccentCyan else BorderDark,
                                                    RoundedCornerShape(10.dp)
                                                )
                                                .clickable {
                                                    viewModel.toggleKnowledgeItemActive(item.id, item.type, item.isActive)
                                                }
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = if (item.type == "JD") Icons.Default.Work else Icons.Default.Description,
                                                contentDescription = null,
                                                tint = if (item.isActive) AccentCyan else TextSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    item.title,
                                                    fontSize = 12.sp,
                                                    color = AppTextPrimary,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Text(
                                                    "${item.type} • Tap to ${if (item.isActive) "deactivate" else "activate"}",
                                                    fontSize = 10.sp,
                                                    color = if (item.isActive) AccentCyan else TextSecondary
                                                )
                                            }
                                            if (item.isActive) {
                                                Icon(
                                                    Icons.Default.Check,
                                                    contentDescription = "Active context",
                                                    tint = AccentCyan,
                                                    modifier = Modifier.size(16.dp).padding(horizontal = 2.dp)
                                                )
                                            }
                                            IconButton(
                                                onClick = { viewModel.deleteKnowledgeItem(item.id) },
                                                modifier = Modifier.size(24.dp).testTag("delete_asset_${item.id}")
                                            ) {
                                                Icon(
                                                    Icons.Default.Delete,
                                                    contentDescription = "Delete item",
                                                    tint = Color.Red.copy(alpha = 0.7f),
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        // INTERVIEW SIMULATOR (Mock Interview panels)
                        Column(modifier = Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Mock Interviews & Records",
                                    fontSize = 12.sp,
                                    color = TextSecondary,
                                    fontWeight = FontWeight.SemiBold
                                )

                                TextButton(
                                    onClick = { showCreateInterviewDialog = true },
                                    modifier = Modifier.testTag("launch_new_interview_form"),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text("New Session", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }

                            // Quick swap back to standard Chatbot
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (activeSessionId == 0) UserBubbleBg else SpaceDarkBg)
                                    .border(
                                        1.dp,
                                        if (activeSessionId == 0) AccentCyan else BorderDark,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .clickable {
                                        onStopSpeaking()
                                        viewModel.selectSession(0)
                                    }
                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.Settings,
                                    contentDescription = null,
                                    tint = if (activeSessionId == 0) AccentCyan else TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        "General Assistant Chatbot",
                                        fontSize = 12.sp,
                                        color = AppTextPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        "Active Conversational Practice Hub",
                                        fontSize = 10.sp,
                                        color = if (activeSessionId == 0) AccentCyan else TextSecondary
                                            )
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            if (interviewSessions.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .border(1.dp, BorderDark, RoundedCornerShape(8.dp))
                                        .padding(16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        "No past mock interviews.\nTap 'New Session' above to launch an interactive interview.",
                                        fontSize = 11.sp,
                                        color = TextSecondary,
                                        textAlign = TextAlign.Center,
                                        lineHeight = 16.sp
                                    )
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    items(interviewSessions) { session ->
                                        val isActive = (session.id == activeSessionId)
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (isActive) UserBubbleBg else SpaceDarkBg)
                                                .border(
                                                    1.dp,
                                                    if (isActive) AccentCyan else BorderDark,
                                                    RoundedCornerShape(10.dp)
                                                )
                                                .clickable {
                                                    onStopSpeaking()
                                                    viewModel.selectSession(session.id)
                                                }
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                Icons.Default.Work,
                                                contentDescription = null,
                                                tint = if (isActive) AccentCyan else TextSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    session.jobTitle,
                                                    fontSize = 12.sp,
                                                    color = AppTextPrimary,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Text(
                                                    session.company,
                                                    fontSize = 10.sp,
                                                    color = if (isActive) AccentCyan else TextSecondary
                                                )
                                            }
                                            IconButton(
                                                onClick = { viewModel.deleteInterviewSession(session.id) },
                                                modifier = Modifier.size(24.dp).testTag("delete_session_${session.id}")
                                            ) {
                                                Icon(
                                                    Icons.Default.Delete,
                                                    contentDescription = "Delete session",
                                                    tint = Color.Red.copy(alpha = 0.7f),
                                                    modifier = Modifier.size(14.dp)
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

            Spacer(modifier = Modifier.width(16.dp))

            // ================== RIGHT PANEL: DIALOGUE CONSOLE (Weight = 0.65) ==================
            Column(
                modifier = Modifier
                    .weight(0.65f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, BorderDark, RoundedCornerShape(16.dp))
                    .background(SurfaceDark)
            ) {
                // Dialogue console header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(UserBubbleBg)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = if (activeSessionId == 0) "GENERAL AI CONVERSATION Practice" else "LIVE TECHNICAL INTERVIEW SIMULATION",
                            fontSize = 10.sp,
                            color = AccentCyan,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                        Text(
                            text = if (activeSessionId == 0) "Dialogue Console" else "${activeSession?.jobTitle} @ ${activeSession?.company}",
                            fontSize = 15.sp,
                            color = AppTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // Reset Session / Erase conversation
                    OutlinedButton(
                        onClick = { onStopSpeaking(); viewModel.clearActiveChatHistory() },
                        modifier = Modifier.height(32.dp).testTag("clear_chat_log"),
                        border = BorderStroke(1.dp, Color.Red.copy(alpha = 0.5f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.Red),
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Icon(Icons.Default.Clear, contentDescription = null, modifier = Modifier.size(12.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Reset Log", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }

                if (!hasMicPermission) {
                    // Urgent Mic permission alert box centered inside the console
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                            border = BorderStroke(1.dp, AccentCyan),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(Icons.Default.Mic, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(48.dp))
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    "Microphone Access Required",
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    fontSize = 18.sp
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    "To initiate Speak and reply (VV/VT) interactions with Google's fast AI models, authorize microphone captures.",
                                    fontSize = 13.sp,
                                    color = TextSecondary,
                                    textAlign = TextAlign.Center,
                                    lineHeight = 20.sp
                                )
                                Spacer(modifier = Modifier.height(16.dp))
                                Button(
                                    onClick = { onRequestPermission() },
                                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = SpaceDarkBg),
                                    modifier = Modifier.testTag("grant_mic_permission_btn")
                                ) {
                                    Text("Grant Mic Permission", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                } else {
                    // Chat Messages column with high spacing & double line heights
                    val scrollState = rememberLazyListState()
                    LaunchedEffect(activeMessagesList.size, partialTranscriptText) {
                        if (activeMessagesList.isNotEmpty() || partialTranscriptText.isNotEmpty()) {
                            scrollState.animateScrollToItem((activeMessagesList.size + (if (partialTranscriptText.isNotEmpty()) 1 else 0)).coerceAtLeast(0))
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        if (activeMessagesList.isEmpty() && partialTranscriptText.isEmpty()) {
                            // Blank state
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                if (activeSessionId > 0) {
                                    Text(
                                        "No messages recorded for this interview session. Tap the large microphone below and introduce yourself to get started!",
                                        fontSize = 14.sp,
                                        color = TextSecondary,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(horizontal = 32.dp),
                                        lineHeight = 22.sp
                                    )
                                } else {
                                    Icon(
                                        Icons.Default.QuestionAnswer,
                                        contentDescription = null,
                                        tint = BorderDark,
                                        modifier = Modifier.size(56.dp)
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        "Welcome to the Fast Voice AI.\nActivating resumes or JDs on the left injects context.\nTap Mic to speak, or utilize bottom terminal input.",
                                        fontSize = 13.sp,
                                        color = TextSecondary,
                                        textAlign = TextAlign.Center,
                                        lineHeight = 20.sp
                                    )
                                }
                            }
                        } else {
                            LazyColumn(
                                state = scrollState,
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                items(activeMessagesList) { message ->
                                    val isModel = message.role == "model"
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalAlignment = if (isModel) Alignment.Start else Alignment.End
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(0.92f),
                                            horizontalArrangement = if (isModel) Arrangement.Start else Arrangement.End
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(
                                                        RoundedCornerShape(
                                                            topStart = 16.dp,
                                                            topEnd = 16.dp,
                                                            bottomStart = if (isModel) 0.dp else 16.dp,
                                                            bottomEnd = if (isModel) 16.dp else 0.dp
                                                        )
                                                    )
                                                    .background(if (isModel) SurfaceDark else UserBubbleBg)
                                                    .border(
                                                        1.dp,
                                                        if (isModel) BorderDark else Color.Transparent,
                                                        RoundedCornerShape(
                                                            topStart = 16.dp,
                                                            topEnd = 16.dp,
                                                            bottomStart = if (isModel) 0.dp else 16.dp,
                                                            bottomEnd = if (isModel) 16.dp else 0.dp
                                                        )
                                                    )
                                                    .padding(horizontal = 18.dp, vertical = 12.dp)
                                            ) {
                                                // LANDSCAPE TEXT EASIER READING FOCUS
                                                // Highly legible spacious text settings
                                                Text(
                                                    text = message.text,
                                                    color = AppTextPrimary,
                                                    fontSize = if (isModel) 19.sp else 17.sp,
                                                    lineHeight = if (isModel) 30.sp else 26.sp,
                                                    fontWeight = if (isModel) FontWeight.Medium else FontWeight.Normal,
                                                    fontFamily = if (isModel) FontFamily.SansSerif else FontFamily.Default
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = if (isModel) "AI ASSISTANT" else "YOU",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isModel) AccentCyan else AccentTeal,
                                            modifier = Modifier.padding(horizontal = 6.dp)
                                        )
                                    }
                                }

                                // Render partial speech transcript card reactively
                                if (partialTranscriptText.isNotEmpty()) {
                                    item {
                                        Column(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalAlignment = Alignment.End
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth(0.85f)
                                                    .clip(RoundedCornerShape(16.dp))
                                                    .background(UserBubbleBg.copy(alpha = 0.5f))
                                                    .border(2.dp, AccentCyan, RoundedCornerShape(16.dp))
                                                    .padding(14.dp)
                                            ) {
                                                Text(
                                                    text = "$partialTranscriptText...",
                                                    color = AppTextPrimary,
                                                    fontSize = 17.sp,
                                                    lineHeight = 26.sp,
                                                    fontWeight = FontWeight.Normal
                                                )
                                            }
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = "HYBRID TRANSCRIBING...",
                                                color = AccentCyan,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 8.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // VOICE HUD CONTROLS CARD & WAVE CANVAS
                    Card(
                        colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                        modifier = Modifier.fillMaxWidth().border(
                            1.dp,
                            BorderDark,
                            RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            // Row 1: RMS Decibel Wave Form
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(44.dp)
                                    .background(SpaceDarkBg, RoundedCornerShape(8.dp))
                                    .padding(4.dp)
                            ) {
                                val width = size.width
                                val height = size.height
                                val centerY = height / 2f

                                if (isListenMode) {
                                    // Animated audio sampling pillars
                                    val pillarCount = 21
                                    val pillarWidth = 6.dp.toPx()
                                    val gap = 4.dp.toPx()
                                    val totalWidth = pillarCount * pillarWidth + (pillarCount - 1) * gap
                                    val onsetX = (width - totalWidth) / 2f

                                    for (i in 0 until pillarCount) {
                                        // Generate animated heights driven by live volume
                                        val waveCycle = ((Math.sin(i * 0.4 + System.currentTimeMillis() * 0.02) + 1.0) / 2.0).toFloat()
                                        val resonanceHeight = height * 0.85f * volumeLevel
                                        val pHeight = (resonanceHeight * waveCycle + 3.dp.toPx()).coerceAtLeast(4.dp.toPx()).toFloat()

                                        val x = onsetX + i * (pillarWidth + gap)
                                        drawRoundRect(
                                            color = AccentCyan,
                                            topLeft = Offset(x, centerY - pHeight / 2f),
                                            size = Size(pillarWidth, pHeight),
                                            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                                        )
                                    }
                                } else if (isThinking) {
                                    // Soft neon glowing dot loop representation
                                    val dotCount = 5
                                    val r = 5.dp.toPx()
                                    val totalSpace = dotCount * r * 2 + (dotCount - 1) * 12.dp.toPx()
                                    val startX = (width - totalSpace) / 2f

                                    for (i in 0 until dotCount) {
                                        val offsetFactor = Math.sin(System.currentTimeMillis() * 0.007 + i * 0.8)
                                        val adjustedY = centerY + (10.dp.toPx() * offsetFactor).toFloat()
                                        drawCircle(
                                            color = AccentTeal,
                                            radius = r,
                                            center = Offset(startX + i * (r * 2 + 12.dp.toPx()), adjustedY)
                                        )
                                    }
                                } else if (isSpeaking) {
                                    // Elegant speech wave
                                    val pillarCount = 21
                                    val pillarWidth = 6.dp.toPx()
                                    val gap = 4.dp.toPx()
                                    val totalWidth = pillarCount * pillarWidth + (pillarCount - 1) * gap
                                    val onsetX = (width - totalWidth) / 2f

                                    for (i in 0 until pillarCount) {
                                        val waveCycle = ((Math.sin(i * 0.3 + System.currentTimeMillis() * 0.015) + 1.0) / 2.0).toFloat()
                                        val resonanceHeight = height * 0.55f
                                        val pHeight = (resonanceHeight * waveCycle + 3.dp.toPx()).coerceAtLeast(4.dp.toPx()).toFloat()

                                        val x = onsetX + i * (pillarWidth + gap)
                                        drawRoundRect(
                                            color = AccentPurple,
                                            topLeft = Offset(x, centerY - pHeight / 2f),
                                            size = Size(pillarWidth, pHeight),
                                            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                                        )
                                    }
                                } else {
                                    // Flat line representation
                                    drawLine(
                                        color = BorderDark,
                                        start = Offset(16.dp.toPx(), centerY),
                                        end = Offset(width - 16.dp.toPx(), centerY),
                                        strokeWidth = 2.dp.toPx()
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            // Row 2: Status Message HUD + Mic Button controls + Keyboard entry fallback
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                // Status textual display
                                Column(modifier = Modifier.weight(0.28f)) {
                                    Text(
                                        text = "STATUS",
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = AccentCyan
                                    )
                                    Text(
                                        text = statusMsg.uppercase(Locale.ROOT),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = AppTextPrimary,
                                        maxLines = 1
                                    )
                                }

                                // Centered glowing physical microphone controller button
                                Box(
                                    modifier = Modifier
                                        .weight(0.3f)
                                        .height(72.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    // Pulsing Background rings active listing
                                    if (isListenMode) {
                                        val infiniteTransition = rememberInfiniteTransition(label = "pulse")
                                        val pulseScale by infiniteTransition.animateFloat(
                                            initialValue = 1f,
                                            targetValue = 1.4f,
                                            animationSpec = infiniteRepeatable(
                                                animation = tween(1100, easing = LinearOutSlowInEasing),
                                                repeatMode = RepeatMode.Restart
                                            ),
                                            label = "pulseScale"
                                        )
                                        val pulseAlpha by infiniteTransition.animateFloat(
                                            initialValue = 0.6f,
                                            targetValue = 0f,
                                            animationSpec = infiniteRepeatable(
                                                animation = tween(1100, easing = LinearOutSlowInEasing),
                                                repeatMode = RepeatMode.Restart
                                            ),
                                            label = "pulseAlpha"
                                        )

                                        Box(
                                            modifier = Modifier
                                                .size(56.dp)
                                                .graphicsLayer {
                                                    scaleX = pulseScale
                                                    scaleY = pulseScale
                                                    alpha = pulseAlpha
                                                }
                                                .background(AccentCyan, CircleShape)
                                        )
                                    }

                                    // Primary FAB triggering microphone capture
                                    FloatingActionButton(
                                        onClick = {
                                            if (isListenMode) {
                                                onStopListening()
                                            } else {
                                                onStartListening()
                                            }
                                        },
                                        shape = CircleShape,
                                        containerColor = when {
                                            isListenMode -> AccentCyan
                                            isSpeaking -> AccentPurple
                                            else -> SurfaceDark
                                        },
                                        contentColor = if (isListenMode) SpaceDarkBg else Color.White,
                                        modifier = Modifier
                                            .size(56.dp)
                                            .border(2.dp, AccentCyan, CircleShape)
                                            .testTag("microphone_capture_btn")
                                    ) {
                                        Icon(
                                            imageVector = if (isListenMode) Icons.Default.Stop else Icons.Default.Mic,
                                            contentDescription = if (isListenMode) "Stop capture" else "Trigger microphone input"
                                        )
                                    }
                                }

                                // Text entry terminal box
                                var typeInputText by remember { mutableStateOf("") }
                                val kbController = LocalSoftwareKeyboardController.current

                                Row(
                                    modifier = Modifier
                                        .weight(0.42f)
                                        .height(48.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(SpaceDarkBg)
                                        .border(1.dp, BorderDark, RoundedCornerShape(12.dp))
                                        .padding(horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    BasicTextField(
                                        value = typeInputText,
                                        onValueChange = { typeInputText = it },
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(horizontal = 6.dp)
                                            .testTag("type_message_input"),
                                        textStyle = LocalTextStyle.current.copy(
                                            color = AppTextPrimary,
                                            fontSize = 13.sp
                                        ),
                                        keyboardOptions = KeyboardOptions(
                                            imeAction = ImeAction.Send,
                                            keyboardType = KeyboardType.Text
                                        ),
                                        keyboardActions = KeyboardActions(
                                            onSend = {
                                                if (typeInputText.isNotBlank()) {
                                                    onStopSpeaking()
                                                    viewModel.processSentence(typeInputText) { t -> onSpeakOut(t) }
                                                    typeInputText = ""
                                                    kbController?.hide()
                                                }
                                            }
                                        ),
                                        decorationBox = { innerTextField ->
                                            Box(modifier = Modifier.fillMaxWidth()) {
                                                if (typeInputText.isEmpty()) {
                                                    Text(
                                                        text = "Type text query...",
                                                        color = TextSecondary,
                                                        fontSize = 12.sp
                                                    )
                                                }
                                                innerTextField()
                                            }
                                        }
                                    )

                                    IconButton(
                                        onClick = {
                                            if (typeInputText.isNotBlank()) {
                                                onStopSpeaking()
                                                viewModel.processSentence(typeInputText) { t -> onSpeakOut(t) }
                                                typeInputText = ""
                                                kbController?.hide()
                                            }
                                        },
                                        modifier = Modifier.size(36.dp).testTag("trigger_typed_send_btn")
                                    ) {
                                        Icon(
                                            Icons.Default.Send,
                                            contentDescription = "Send message",
                                            tint = AccentCyan,
                                            modifier = Modifier.size(16.dp)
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

    // =================================== DIALOGS ===================================

    // Dialog 1: Add Resume/JD Resource File
    if (showAddAssetDialog) {
        var assetTitle by remember { mutableStateOf("") }
        var assetCategory by remember { mutableStateOf("Resume") } // "Resume" or "JD"
        var assetContentText by remember { mutableStateOf("") }

        Dialog(onDismissRequest = { showAddAssetDialog = false }) {
            Card(
                colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                modifier = Modifier
                    .fillMaxWidth(0.85f)
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, BorderDark, RoundedCornerShape(16.dp)),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "Onboard Credentials Asset",
                        style = MaterialTheme.typography.titleLarge,
                        color = AppTextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    TextField(
                        value = assetTitle,
                        onValueChange = { assetTitle = it },
                        label = { Text("Title / Filename") },
                        modifier = Modifier.fillMaxWidth().testTag("asset_title_input"),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = SpaceDarkBg,
                            unfocusedContainerColor = SpaceDarkBg,
                            focusedTextColor = AppTextPrimary,
                            unfocusedTextColor = AppTextPrimary,
                            focusedLabelColor = TextSecondary,
                            unfocusedLabelColor = TextSecondary
                        )
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // Dropdown simulation for Category selection
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(SpaceDarkBg)
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Button(
                            onClick = { assetCategory = "Resume" },
                            modifier = Modifier.weight(1f).testTag("select_type_resume"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (assetCategory == "Resume") AccentCyan else BorderDark,
                                contentColor = if (assetCategory == "Resume") Color.White else TextSecondary
                            ),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Resume", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        Button(
                            onClick = { assetCategory = "JD" },
                            modifier = Modifier.weight(1f).testTag("select_type_jd"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (assetCategory == "JD") AccentCyan else BorderDark,
                                contentColor = if (assetCategory == "JD") Color.White else TextSecondary
                            ),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Job Description (JD)", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    TextField(
                        value = assetContentText,
                        onValueChange = { assetContentText = it },
                        label = { Text("Paste Plain Text Content Here") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .testTag("asset_content_input"),
                        maxLines = 10,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = SpaceDarkBg,
                            unfocusedContainerColor = SpaceDarkBg,
                            focusedTextColor = AppTextPrimary,
                            unfocusedTextColor = AppTextPrimary,
                            focusedLabelColor = TextSecondary,
                            unfocusedLabelColor = TextSecondary
                        )
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showAddAssetDialog = false },
                            modifier = Modifier.weight(1f),
                            border = BorderStroke(1.dp, BorderDark)
                        ) {
                            Text("Cancel", color = TextSecondary)
                        }
                        Button(
                            onClick = {
                                if (assetTitle.isNotBlank() && assetContentText.isNotBlank()) {
                                    viewModel.addKnowledgeItem(
                                        type = if (assetCategory == "Resume") "RESUME" else "JD",
                                        title = assetTitle,
                                        content = assetContentText
                                    )
                                    showAddAssetDialog = false
                                } else {
                                    Toast.makeText(context,"Please fill in all inputs", Toast.LENGTH_SHORT).show()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.White),
                            modifier = Modifier.weight(1f).testTag("save_asset_btn")
                        ) {
                            Text("Onboard File", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }

    // Dialog 2: Launch New Mock Interview (Setup Target Title/Company)
    if (showCreateInterviewDialog) {
        var jobText by remember { mutableStateOf("") }
        var companyText by remember { mutableStateOf("") }

        Dialog(onDismissRequest = { showCreateInterviewDialog = false }) {
            Card(
                colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                modifier = Modifier
                    .fillMaxWidth(0.85f)
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, BorderDark, RoundedCornerShape(16.dp)),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "Configure Interactive Mock Interview",
                        style = MaterialTheme.typography.titleMedium,
                        color = AppTextPrimary,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "We will instruct Gemini to acts as an expert interviewer based on any selected job parameters.",
                        fontSize = 11.sp,
                        color = TextSecondary,
                        textAlign = TextAlign.Center,
                        lineHeight = 16.sp
                    )
                    Spacer(modifier = Modifier.height(14.dp))

                    TextField(
                        value = jobText,
                        onValueChange = { jobText = it },
                        label = { Text("Job Position Title (e.g. Android Lead)") },
                        modifier = Modifier.fillMaxWidth().testTag("interview_job_title_input"),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = SpaceDarkBg,
                            unfocusedContainerColor = SpaceDarkBg,
                            focusedTextColor = AppTextPrimary,
                            unfocusedTextColor = AppTextPrimary,
                            focusedLabelColor = TextSecondary,
                            unfocusedLabelColor = TextSecondary
                        )
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    TextField(
                        value = companyText,
                        onValueChange = { companyText = it },
                        label = { Text("Target Company (e.g. Google)") },
                        modifier = Modifier.fillMaxWidth().testTag("interview_company_input"),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = SpaceDarkBg,
                            unfocusedContainerColor = SpaceDarkBg,
                            focusedTextColor = AppTextPrimary,
                            unfocusedTextColor = AppTextPrimary,
                            focusedLabelColor = TextSecondary,
                            unfocusedLabelColor = TextSecondary
                        )
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showCreateInterviewDialog = false },
                            modifier = Modifier.weight(1f),
                            border = BorderStroke(1.dp, BorderDark)
                        ) {
                            Text("Cancel", color = TextSecondary)
                        }
                        Button(
                            onClick = {
                                if (jobText.isNotBlank() && companyText.isNotBlank()) {
                                    viewModel.startNewInterview(jobText, companyText) { welcome ->
                                        onSpeakOut(welcome) // Speak out initial introduction greeting automatically
                                    }
                                    showCreateInterviewDialog = false
                                } else {
                                    Toast.makeText(context,"Please input Job title & Company", Toast.LENGTH_SHORT).show()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.White),
                            modifier = Modifier.weight(1f).testTag("confirm_launch_interview")
                        ) {
                            Text("Launch Simulator", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

// BasicTextField replacement support styling
@Composable
fun BasicTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    textStyle: androidx.compose.ui.text.TextStyle = LocalTextStyle.current,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    decorationBox: @Composable (@Composable () -> Unit) -> Unit = @Composable { innerTextField -> innerTextField() }
) {
    androidx.compose.foundation.text.BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        textStyle = textStyle,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        decorationBox = decorationBox
    )
}
