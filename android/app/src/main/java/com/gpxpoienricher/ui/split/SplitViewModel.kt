package com.gpxpoienricher.ui.split

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.chaquo.python.Python
import com.gpxpoienricher.LogCallback
import com.gpxpoienricher.io.GpxDownloadsExporter
import com.gpxpoienricher.io.documentName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files

class SplitViewModel(app: Application) : AndroidViewModel(app) {

    private val _inputUri = MutableLiveData<Uri?>()
    val inputUri: LiveData<Uri?> = _inputUri

    private val _inputName = MutableLiveData<String?>()
    val inputName: LiveData<String?> = _inputName

    private val _isRunning = MutableLiveData(false)
    val isRunning: LiveData<Boolean> = _isRunning

    private val _logLines = MutableLiveData<MutableList<String>>(mutableListOf())
    val logLines: LiveData<MutableList<String>> = _logLines

    private val _snackbar = MutableLiveData<String?>()
    val snackbar: LiveData<String?> = _snackbar

    private var job: Job? = null

    fun setInputFile(uri: Uri) {
        val name = fileName(uri)
        _inputUri.value = uri.takeIf { name != null }
        _inputName.value = name
    }

    fun run(segments: Int) {
        if (job?.isCompleted == false) return
        if (segments < 2) { _snackbar.value = "Segments must be at least 2"; return }
        val inputUri = _inputUri.value ?: run { _snackbar.value = "Select an input GPX file"; return }
        val inputName = _inputName.value.orEmpty()

        job = viewModelScope.launch {
            _isRunning.value = true
            val logs = mutableListOf<String>()
            _logLines.value = logs

            fun log(msg: String) { logs.add(msg); _logLines.postValue(ArrayList(logs)) }

            try {
                withContext(Dispatchers.IO) {
                    val ctx = getApplication<Application>()
                    val workDir = Files.createTempDirectory(ctx.cacheDir.toPath(), "milestones-").toFile()
                    try {
                        val inputFile = File(workDir, "input.gpx")
                        val outputFile = File(workDir, "output.gpx")
                        ctx.contentResolver.openInputStream(inputUri)!!.use { input ->
                            inputFile.outputStream().use { input.copyTo(it) }
                        }

                        val basename = Python.getInstance().getModule("gpx_bridge").callAttr(
                            "split",
                            inputFile.absolutePath, outputFile.absolutePath, inputName,
                            segments, LogCallback(::log),
                        ).toString()

                        ensureActive()
                        val path = GpxDownloadsExporter.exportFile(ctx, outputFile, basename)
                        log("Wrote $segments milestone waypoints (1/$segments–$segments/$segments).")
                        log("Saved to $path")
                        _snackbar.postValue("Saved to $path")
                    } finally {
                        workDir.deleteRecursively()
                    }
                }
            } catch (e: CancellationException) {
                log("Cancelled.")
            } catch (e: Exception) {
                log("ERROR: ${e.message}")
                _snackbar.postValue("Error: ${e.message}")
            } finally {
                _isRunning.value = false
            }
        }
    }

    fun cancel() { job?.cancel() }
    fun clearSnackbar() { _snackbar.value = null }

    fun snapshotInputUri(): Uri? = _inputUri.value

    private fun fileName(uri: Uri): String? =
        documentName(getApplication<Application>().contentResolver, uri)
}
