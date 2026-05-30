package com.example

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppDatabase
import com.example.data.ChatMessage
import com.example.data.DatabaseProvider
import com.example.data.InterviewSession
import com.example.data.KnowledgeBaseItem
import com.example.network.Content
import com.example.network.GenerateContentRequest
import com.example.network.Part
import com.example.network.RetrofitClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val db: AppDatabase = DatabaseProvider.getDatabase(application)
    private val dao = db.chatDao()

    // Configuration / Modes
    private val _isVoiceToVoice = MutableStateFlow(true) // VV = true, VT = false
    val isVoiceToVoice: StateFlow<Boolean> = _isVoiceToVoice.asStateFlow()

    // Active session selection (0 is standard Chatbot, >0 are InterviewSession IDs)
    private val _currentSessionId = MutableStateFlow(0)
    val currentSessionId: StateFlow<Int> = _currentSessionId.asStateFlow()

    // Lists observed from Database
    val allKnowledgeItems: StateFlow<List<KnowledgeBaseItem>> = dao.getAllKnowledgeItemsFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allSessions: StateFlow<List<InterviewSession>> = dao.getAllSessionsFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // UI Feedback state
    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _micVolume = MutableStateFlow(0f) // 0f to 1f representation
    val micVolume: StateFlow<Float> = _micVolume.asStateFlow()

    private val _isAiThinking = MutableStateFlow(false)
    val isAiThinking: StateFlow<Boolean> = _isAiThinking.asStateFlow()

    private val _isAiSpeaking = MutableStateFlow(false)
    val isAiSpeaking: StateFlow<Boolean> = _isAiSpeaking.asStateFlow()

    private val _statusMessage = MutableStateFlow("Ready to Chat")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    // Dynamic message stream for the active session
    val activeMessages: StateFlow<List<ChatMessage>> = _currentSessionId
        .flatMapLatest { sessionId ->
            dao.getMessagesBySessionFlow(sessionId)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // API Key
    private val apiKey: String = BuildConfig.GEMINI_API_KEY

    fun setVoiceMode(enabled: Boolean) {
        _isVoiceToVoice.value = enabled
    }

    fun setListening(listening: Boolean) {
        _isListening.value = listening
        if (listening) {
            _statusMessage.value = "Listening to your voice..."
            _partialTranscript.value = ""
        } else {
            _statusMessage.value = "Ready"
            _micVolume.value = 0f
        }
    }

    fun setPartialTranscript(text: String) {
        _partialTranscript.value = text
        if (text.isNotEmpty()) {
            _statusMessage.value = "Hearing: $text"
        }
    }

    fun setMicVolume(rmsDb: Float) {
        // Convert typical RMS DB range (-2dB to 10dB) into a normalized float 0f-1f
        val clamped = (rmsDb + 2f).coerceIn(0f, 12f)
        _micVolume.value = clamped / 12f
    }

    fun setAiSpeaking(speaking: Boolean) {
        _isAiSpeaking.value = speaking
        _statusMessage.value = if (speaking) "Speaking..." else "Ready"
    }

    fun selectSession(sessionId: Int) {
        _currentSessionId.value = sessionId
    }

    // Knowledge Base Operations
    fun addKnowledgeItem(type: String, title: String, content: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val item = KnowledgeBaseItem(type = type, title = title, content = content)
            dao.insertKnowledgeItem(item)
        }
    }

    fun toggleKnowledgeItemActive(id: Int, type: String, currentActive: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            if (currentActive) {
                // Just toggle off
                val item = allKnowledgeItems.value.find { it.id == id }
                if (item != null) {
                    dao.insertKnowledgeItem(item.copy(isActive = false))
                }
            } else {
                // Set this active and deactivate other of same type
                dao.activateItem(id, type)
            }
        }
    }

    fun deleteKnowledgeItem(id: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.deleteKnowledgeItemById(id)
        }
    }

    // Interview Sessions Operations
    fun startNewInterview(jobTitle: String, company: String, onStartSpeak: (String) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            // Create interview record
            val session = InterviewSession(jobTitle = jobTitle, company = company)
            val sessionId = dao.insertSession(session).toInt()
            _currentSessionId.value = sessionId

            // Add greeting
            val greeting = "Hello! I am your AI Technical Interviewer today. We are conducting a mock technical interview for the position of $jobTitle at $company. Let's begin. Could you please introduce yourself and outline your background?"
            val modelMsg = ChatMessage(
                sessionId = sessionId,
                role = "model",
                text = greeting,
                mode = if (_isVoiceToVoice.value) "VV" else "VT"
            )
            dao.insertMessage(modelMsg)

            if (_isVoiceToVoice.value) {
                withContext(Dispatchers.Main) {
                    onStartSpeak(greeting)
                }
            }
        }
    }

    fun deleteInterviewSession(id: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.deleteSessionById(id)
            if (_currentSessionId.value == id) {
                _currentSessionId.value = 0 // fallback to assistant chat
            }
            dao.clearMessagesBySession(id)
        }
    }

    fun clearActiveChatHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            dao.clearMessagesBySession(_currentSessionId.value)
        }
    }

    // Process spoken transcript or typed text
    fun processSentence(text: String, onSpeakResponse: (String) -> Unit) {
        if (text.isBlank()) return
        viewModelScope.launch(Dispatchers.Main) {
            _partialTranscript.value = ""
            sendMessageStream(text, onSpeakResponse)
        }
    }

    private suspend fun sendMessageStream(userText: String, onSpeakResponse: (String) -> Unit) {
        val sessionId = _currentSessionId.value
        // Save user message
        val userMsg = ChatMessage(
            sessionId = sessionId,
            role = "user",
            text = userText,
            mode = if (_isVoiceToVoice.value) "VV" else "VT"
        )
        withContext(Dispatchers.IO) {
            dao.insertMessage(userMsg)
        }

        _isAiThinking.value = true
        _statusMessage.value = "Thinking..."

        try {
            val messages = withContext(Dispatchers.IO) {
                dao.getMessagesBySession(sessionId).takeLast(12)
            }

            // Obtain active JD and Active Resume texts
            val activeItems = allKnowledgeItems.value
            val jdEntity = activeItems.find { it.type == "JD" && it.isActive }
            val resumeEntity = activeItems.find { it.type == "RESUME" && it.isActive }

            val jdText = jdEntity?.content ?: "None active."
            val resumeText = resumeEntity?.content ?: "None active."

            // Assemble system instructions
            val sysInstructionText = if (sessionId > 0) {
                val session = allSessions.value.find { it.id == sessionId }
                val job = session?.jobTitle ?: "Technical Role"
                val comp = session?.company ?: "Tech Company"

                """
                You are a direct, objective, and highly professional AI Technical Interviewer specializing in assessing candidates for the position of $job at $comp.
                
                CONSTRAINTS:
                1. DYNAMIC ACCELERATED LATENCY CONTEXT: Your spoken response will be synthethized as speech. Long, flowery, windy, or overly-polite replies are strictly forbidden (it increases processing latency).
                2. Keep responses brief: exactly 1 to 2 clear, impactful sentences. Do NOT go over 35 words. Always be highly concise.
                3. We have provided some candidate files below to calibrate the technical difficulty level. Focus on genuine technical evaluation.
                
                TECHNICAL CONTEXT:
                - Target Position Job Description (JD): $jdText
                - Candidate's Resume Profile: $resumeText

                STRUCTURE OF INTERVIEW CHAT:
                - Ask exactly one precise technical question at a time.
                - Evaluate the answer provided by the user briefly and constructively, then move immediately to the next question.
                - Keep the interaction natural, realistic, and expert.
                """.trimIndent()
            } else {
                """
                You are a lightning-fast Voice AI Career Chatbot assistant designed for tablets/mobiles in landscape mode.
                
                CONSTRAINTS:
                1. CONCISE VOICE DESIGN: All your output text must be optimized for easy scanning and fast speech synthesis. Respond in maximum 2 clear, useful sentences (or under 35 words).
                2. You are fully aware of these candidate assets:
                   - Current Job Description Context (JD): $jdText
                   - Candidate Resume Profile: $resumeText
                3. Help the user optimize credentials, practice interview questions, decode JDs, or match skills.
                4. Tone: friendly, energetic, professional, clear.
                """.trimIndent()
            }

            // Create contents for Gemini
            val contentsList = messages.map { msg ->
                Content(
                    role = if (msg.role == "user") "user" else "model",
                    parts = listOf(Part(text = msg.text))
                )
            }

            val request = GenerateContentRequest(
                contents = contentsList,
                systemInstruction = Content(parts = listOf(Part(text = sysInstructionText)))
            )

            // Submit REST query
            val response = withContext(Dispatchers.IO) {
                RetrofitClient.service.generateContent(apiKey, request)
            }

            val replyText = response.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text
                ?: "I'm sorry, I couldn't process that response. Could you please rephrase?"

            // Save model message
            val modelMsg = ChatMessage(
                sessionId = sessionId,
                role = "model",
                text = replyText,
                mode = if (_isVoiceToVoice.value) "VV" else "VT"
            )
            withContext(Dispatchers.IO) {
                dao.insertMessage(modelMsg)
            }

            _statusMessage.value = if (_isVoiceToVoice.value) "Speaking..." else "Ready"
            if (_isVoiceToVoice.value) {
                onSpeakResponse(replyText)
            }

        } catch (e: Exception) {
            val errorText = "Connection lost. Please try again! (Error: ${e.localizedMessage})"
            val errorMsg = ChatMessage(
                sessionId = sessionId,
                role = "model",
                text = errorText,
                mode = if (_isVoiceToVoice.value) "VV" else "VT"
            )
            withContext(Dispatchers.IO) {
                dao.insertMessage(errorMsg)
            }
            _statusMessage.value = "Error occurred"
            if (_isVoiceToVoice.value) {
                onSpeakResponse("I encountered a connection error. Please tap the mic and try again.")
            }
        } finally {
            _isAiThinking.value = false
        }
    }
}
