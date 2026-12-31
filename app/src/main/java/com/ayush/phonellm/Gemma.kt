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
import kotlinx.coroutines.withContext
import java.io.File

/** Thin wrapper around the on-device Gemma 4 E2B model (LiteRT-LM). */
class Gemma(private val context: Context) {
    private var engine: Engine? = null

    val modelFile: File
        get() = File(context.getExternalFilesDir(null), MODEL_NAME)

    val modelPresent: Boolean get() = modelFile.exists()

    var backendName = "CPU"
        private set

    suspend fun load() = withContext(Dispatchers.Default) {
        if (engine != null) return@withContext
        // Try the GPU first; fall back to CPU if the device cannot run the model on it.
        for ((name, backend) in listOf<Pair<String, () -> Backend>>("GPU" to { Backend.GPU() }, "CPU" to { Backend.CPU() })) {
            try {
                val e = Engine(EngineConfig(modelPath = modelFile.path, backend = backend(), cacheDir = context.cacheDir.path, maxNumTokens = 3072))
                e.initialize()
                engine = e
                backendName = name
                return@withContext
            } catch (t: Throwable) {
                if (name == "CPU") throw t
            }
        }
    }

    /** Streams the model's reply to [prompt] as text chunks. One fresh conversation per call. */
    fun generate(system: String, prompt: String): Flow<String> {
        val e = checkNotNull(engine) { "Model not loaded" }
        val conversation = e.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(system),
                samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.7),
            )
        )
        return conversation.sendMessageStream(prompt)
            .map { it.toString() }
            .flowOn(Dispatchers.Default)
    }

    fun close() {
        engine?.close()
        engine = null
    }

    companion object {
        const val MODEL_NAME = "gemma-4-E2B-it.litertlm"
    }
}
