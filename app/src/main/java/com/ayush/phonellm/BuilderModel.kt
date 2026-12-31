package com.ayush.phonellm

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Builder state that outlives the screen: rotating the phone or switching apps no longer cancels a
 * build. The model starts loading as soon as the app opens, so the first build does not wait for it.
 */
class BuilderModel(app: Application) : AndroidViewModel(app) {
    private val gemma = Gemma.shared(app)
    private val store = MiniAppStore(app)

    var apps by mutableStateOf(store.list()); private set
    var status by mutableStateOf(if (gemma.modelPresent) "Getting the model ready..." else "Model missing"); private set
    var output by mutableStateOf(""); private set
    var busy by mutableStateOf(false); private set
    var elapsed by mutableStateOf(0); private set
    var prompt by mutableStateOf("")
    var editing by mutableStateOf<MiniApp?>(null)

    /** Set when a build finishes; the screen opens it once and clears it. */
    var justBuilt by mutableStateOf<MiniApp?>(null)

    private var job: Job? = null

    val modelPresent get() = gemma.modelPresent
    val modelPath: String get() = gemma.modelFile.path

    init {
        if (gemma.modelPresent) viewModelScope.launch {
            try {
                gemma.load()
                if (!busy) status = "Ready (${gemma.backendName})"
            } catch (e: Exception) {
                status = "Model failed to load: ${e.message}"
            }
        }
    }

    fun refresh() { apps = store.list() }

    fun build() {
        val request = prompt.trim()
        if (request.isEmpty() || busy) return
        val target = editing
        busy = true
        output = ""
        elapsed = 0
        val ticker = viewModelScope.launch { while (true) { delay(1000); elapsed++ } }
        job = viewModelScope.launch {
            try {
                status = "Loading model..."
                gemma.load()
                status = if (target == null) "Building..." else "Changing ${target.title}..."
                val message = target?.let { Prompts.edit(store.html(it.id).orEmpty(), request) } ?: Prompts.create(request)
                gemma.generate(Prompts.SYSTEM, message).collect { output += it }
                val saved = store.save(target?.id, target?.prompt ?: request, Prompts.extractHtml(output))
                refresh()
                status = "Built ${saved.title} in ${elapsed}s"
                prompt = ""
                editing = null
                justBuilt = saved
                // A changed app should show its new look on the home screen too.
                if (target != null) Snapshots.render(getApplication(), saved.id) { bmp ->
                    if (bmp != null) Snapshots.save(getApplication(), saved.id, bmp)
                    MiniAppWidget.refresh(getApplication(), saved.id)
                }
            } catch (e: CancellationException) {
                status = "Stopped"
            } catch (e: Exception) {
                status = "Error: ${e.message}"
            } finally {
                ticker.cancel()
                busy = false
            }
        }
    }

    fun stop() { job?.cancel() }

    fun delete(app: MiniApp) {
        val ctx = getApplication<Application>()
        store.delete(app.id)
        Snapshots.delete(ctx, app.id)
        Grants.clear(ctx, app.id)
        MiniAppWidget.refresh(ctx, app.id)
        if (editing?.id == app.id) editing = null
        refresh()
    }
}
