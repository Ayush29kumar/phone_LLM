package com.ayush.phonellm

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import java.io.File

/** Thin wrapper around the on-device Gemma 4 E2B model (LiteRT-LM). */
class Gemma private constructor(private val context: Context) {
    @Volatile private var engine: Engine? = null
    private val loadLock = kotlinx.coroutines.sync.Mutex()
    private val genLock = kotlinx.coroutines.sync.Mutex()

    val modelFile: File
        get() = File(context.getExternalFilesDir(null), MODEL_NAME)

    val modelPresent: Boolean get() = modelFile.exists()

    var backendName = "CPU"
        private set

    suspend fun load() = withContext(Dispatchers.Default) { loadLock.lock(); try { loadLocked() } finally { loadLock.unlock() } }

    private fun loadLocked() {
        if (engine != null) return
        // Try the GPU first; fall back to CPU if the device cannot run the model on it.
        for ((name, backend) in listOf<Pair<String, () -> Backend>>("GPU" to { Backend.GPU() }, "CPU" to { Backend.CPU() })) {
            try {
                val e = Engine(EngineConfig(modelPath = modelFile.path, backend = backend(), cacheDir = context.cacheDir.path, maxNumTokens = 3072))
                e.initialize()
                engine = e
                backendName = name
                return
            } catch (t: Throwable) {
                if (name == "CPU") throw t
            }
        }
    }

    /** Streams the model's reply to [prompt] as text chunks. One fresh conversation per call. */
    fun generate(system: String, prompt: String, temperature: Double = 0.7): Flow<String> {
        val e = checkNotNull(engine) { "Model not loaded" }
        val conversation = e.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(system),
                samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = temperature),
            )
        )
        // One generation at a time: the builder and a mini-app's phone.ask() share this engine.
        return conversation.sendMessageStream(prompt)
            .map { it.toString() }
            .onStart { genLock.lock() }
            .onCompletion { conversation.close(); genLock.unlock() }
            .flowOn(Dispatchers.Default)
    }

    fun close() {
        engine?.close()
        engine = null
    }

    companion object {
        @Volatile private var instance: Gemma? = null

        /** One engine per process: the model is 2.5 GB, so the builder and mini-apps share it. */
        fun shared(context: Context): Gemma =
            instance ?: synchronized(this) { instance ?: Gemma(context.applicationContext).also { instance = it } }

        const val MODEL_NAME = "gemma-4-E2B-it.litertlm"
    }
}
