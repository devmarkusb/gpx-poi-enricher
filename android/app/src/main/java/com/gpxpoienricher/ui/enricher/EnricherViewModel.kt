package com.gpxpoienricher.ui.enricher

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.chaquo.python.Python
import com.gpxpoienricher.GpxApp
import com.gpxpoienricher.LogCallback
import com.gpxpoienricher.data.ProfileInfo
import com.gpxpoienricher.io.GpxDownloadsExporter
import com.gpxpoienricher.io.documentName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID

class EnricherViewModel(app: Application) : AndroidViewModel(app) {

    private data class ResumeState(
        val inputWorkPath: String,
        val outputWorkPath: String,
        val profileId: String,
        val outputBasename: String,
        val maxKm: Double?,
        val sampleKm: Double?,
        val message: String,
    )

    private val _profiles = MutableLiveData<List<ProfileInfo>>(emptyList())
    val profiles: LiveData<List<ProfileInfo>> = _profiles

    private val _inputUri = MutableLiveData<Uri?>()
    val inputUri: LiveData<Uri?> = _inputUri

    private val _inputName = MutableLiveData<String?>()
    val inputName: LiveData<String?> = _inputName

    private val _isRunning = MutableLiveData(false)
    val isRunning: LiveData<Boolean> = _isRunning

    private val _canResume = MutableLiveData(false)
    val canResume: LiveData<Boolean> = _canResume

    private val _logLines = MutableLiveData<MutableList<String>>(mutableListOf())
    val logLines: LiveData<MutableList<String>> = _logLines

    private val _snackbar = MutableLiveData<String?>()
    val snackbar: LiveData<String?> = _snackbar

    private var job: Job? = null
    private var resumeState: ResumeState? = null
    private var operationId: String? = null

    init {
        reloadProfiles()
    }

    fun reloadProfiles() {
        viewModelScope.launch(Dispatchers.IO) {
            val dir = GpxApp.extractProfiles()
            val json = Python.getInstance().getModule("gpx_bridge")
                .callAttr("list_profiles", dir.absolutePath).toString()
            _profiles.postValue(parseProfiles(json))
        }
    }

    fun setInputFile(uri: Uri) {
        if (_inputUri.value == uri) return
        val name = fileName(uri)
        _inputUri.value = uri.takeIf { name != null }
        _inputName.value = name
        resumeState = null
        _canResume.value = false
    }

    fun run(
        profileIndex: Int,
        maxKm: Double?,
        sampleKm: Double?,
        pointMode: Boolean,
        pointInput: String,
    ) {
        if (job?.isActive == true) return
        if (resumeState != null && !pointMode) {
            resume()
            return
        }
        if (pointMode && resumeState != null) {
            _snackbar.value = "Resume the interrupted track search first"
            return
        }

        val profile = _profiles.value?.getOrNull(profileIndex)
            ?: run { _snackbar.value = "No profile selected"; return }
        val inputUri = _inputUri.value
        val inputName = _inputName.value.orEmpty()
        if (!pointMode && inputUri == null) {
            _snackbar.value = "Select an input GPX file"
            return
        }
        if (pointMode && pointInput.isBlank()) {
            _snackbar.value = "Enter coordinates or a Google Maps link"
            return
        }

        val runId = UUID.randomUUID().toString()
        operationId = runId
        job = viewModelScope.launch {
            _isRunning.value = true
            _canResume.value = false
            val logs = mutableListOf<String>()
            _logLines.value = logs

            fun log(msg: String) { logs.add(msg); _logLines.postValue(ArrayList(logs)) }

            try {
                withContext(Dispatchers.IO) {
                    if (pointMode) {
                        runPointEnrichment(profile.id, pointInput.trim(), maxKm, ::log, runId)
                    } else {
                        val outputBasename = Python.getInstance().getModule("gpx_bridge")
                            .callAttr("track_poi_basename", inputName, profile.id).toString()
                        runEnrichment(
                            profile.id,
                            inputUri!!,
                            outputBasename,
                            maxKm,
                            sampleKm,
                            resume = false,
                            log = ::log,
                            operationId = runId,
                        )
                    }
                }
            } catch (e: CancellationException) {
                log("Cancelled.")
            } catch (e: Exception) {
                log("ERROR: ${e.message}")
                _snackbar.postValue("Error: ${e.message}")
            } finally {
                operationId = null
                _isRunning.value = false
            }
        }
    }

    private fun resume() {
        val state = resumeState ?: return
        if (job?.isActive == true) return

        val runId = UUID.randomUUID().toString()
        operationId = runId
        job = viewModelScope.launch {
            _isRunning.value = true
            val logs = _logLines.value ?: mutableListOf()
            _logLines.value = logs

            fun log(msg: String) { logs.add(msg); _logLines.postValue(ArrayList(logs)) }

            try {
                withContext(Dispatchers.IO) {
                    log("--- Resume ---")
                    runEnrichment(
                        state.profileId,
                        Uri.fromFile(File(state.inputWorkPath)),
                        state.outputBasename,
                        state.maxKm,
                        state.sampleKm,
                        resume = true,
                        log = ::log,
                        operationId = runId,
                        inputWorkPath = state.inputWorkPath,
                        outputWorkPath = state.outputWorkPath,
                    )
                }
            } catch (e: CancellationException) {
                log("Cancelled.")
            } catch (e: Exception) {
                log("ERROR: ${e.message}")
                _snackbar.postValue("Error: ${e.message}")
            } finally {
                operationId = null
                _isRunning.value = false
            }
        }
    }

    private fun runEnrichment(
        profileId: String,
        inputUri: Uri,
        outputBasename: String,
        maxKm: Double?,
        sampleKm: Double?,
        resume: Boolean,
        log: (String) -> Unit,
        operationId: String,
        inputWorkPath: String? = null,
        outputWorkPath: String? = null,
    ) {
        val ctx = getApplication<Application>()
        val workDir = GpxApp.gpxWorkDir().apply { mkdirs() }
        // Distinct operations must not overwrite another model's resumable work,
        // even when their documents have the same display name.
        val tag = "${workTag(inputUri, profileId)}-$operationId"
        val inWork =
            if (inputWorkPath != null) File(inputWorkPath) else File(workDir, "enrich-in-$tag.gpx")
        val outWork =
            if (outputWorkPath != null) File(outputWorkPath) else File(workDir, "enrich-out-$tag.gpx")

        if (!resume) {
            ctx.contentResolver.openInputStream(inputUri)!!.use { input ->
                inWork.outputStream().use { input.copyTo(it) }
            }
        }

        val resultJson = Python.getInstance().getModule("gpx_bridge").callAttr(
            "enrich",
            inWork.absolutePath,
            outWork.absolutePath,
            profileId,
            GpxApp.extractProfiles().absolutePath,
            maxKm,
            sampleKm,
            LogCallback(log),
            resume,
            operationId,
        ).toString()

        val obj = org.json.JSONObject(resultJson)
        if (obj.optBoolean("interrupted", false)) {
            resumeState = ResumeState(
                inputWorkPath = inWork.absolutePath,
                outputWorkPath = outWork.absolutePath,
                profileId = profileId,
                outputBasename = outputBasename,
                maxKm = maxKm,
                sampleKm = sampleKm,
                message = obj.optString("message", "Enrichment interrupted."),
            )
            _canResume.postValue(true)
            _snackbar.postValue(
                "Interrupted — tap Resume enrichment to continue. ${resumeState?.message}",
            )
            return
        }

        resumeState = null
        _canResume.postValue(false)
        try {
            saveResult(outWork, outputBasename, obj.getInt("poi_count"), log)
        } finally {
            inWork.delete()
            outWork.delete()
        }
    }

    private fun runPointEnrichment(
        profileId: String,
        location: String,
        maxKm: Double?,
        log: (String) -> Unit,
        operationId: String,
    ) {
        val ctx = getApplication<Application>()
        val outputDir = Files.createTempDirectory(ctx.cacheDir.toPath(), "point-").toFile()
        try {
            val resultJson = Python.getInstance().getModule("gpx_bridge").callAttr(
                "easy_generate_point",
                location,
                profileId,
                GpxApp.extractProfiles().absolutePath,
                outputDir.absolutePath,
                LogCallback(log),
                maxKm,
                operationId,
            ).toString()

            val obj = org.json.JSONObject(resultJson)
            if (obj.optBoolean("cancelled", false)) return
            val output = File(obj.getString("poi_path"))
            saveResult(output, output.name, obj.getInt("poi_count"), log)
        } finally {
            outputDir.deleteRecursively()
        }
    }

    private fun saveResult(output: File, basename: String, count: Int, log: (String) -> Unit) {
        val path = GpxDownloadsExporter.exportFile(getApplication<Application>(), output, basename)
        log("Wrote $count waypoints. Saved to $path")
        _snackbar.postValue("Found $count POIs. Saved to $path")
    }

    private fun workTag(inputUri: Uri, profileId: String): String {
        val name = fileName(inputUri) ?: inputUri.toString()
        return workTag(name, profileId)
    }

    private fun workTag(source: String, profileId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$source|$profileId".toByteArray())
            .take(8)
            .joinToString("") { "%02x".format(it) }
        return "$profileId-$digest"
    }

    fun cancel() {
        val id = operationId ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { Python.getInstance().getModule("gpx_bridge").callAttr("cancel", id) }
        }
    }

    override fun onCleared() {
        operationId?.let { id ->
            runCatching { Python.getInstance().getModule("gpx_bridge").callAttr("cancel", id) }
        }
        super.onCleared()
    }

    fun clearSnackbar() { _snackbar.value = null }

    fun profileIdAtSpinnerIndex(index: Int): String? = _profiles.value?.getOrNull(index)?.id

    fun snapshotInputUri(): Uri? = _inputUri.value

    private fun fileName(uri: Uri): String? =
        documentName(getApplication<Application>().contentResolver, uri)
    private fun parseProfiles(json: String): List<ProfileInfo> {
        val arr = org.json.JSONArray(json)
        return (0 until arr.length())
            .map { i ->
                val o = arr.getJSONObject(i)
                ProfileInfo(
                    o.getString("id"),
                    o.getString("description"),
                    o.optString("source", "builtin"),
                )
            }
            .sortedWith(compareBy({ it.source == "user" }, { it.description.lowercase() }))
    }
}
