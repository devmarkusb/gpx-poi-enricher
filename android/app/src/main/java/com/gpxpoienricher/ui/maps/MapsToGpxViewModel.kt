package com.gpxpoienricher.ui.maps

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.chaquo.python.Python
import com.gpxpoienricher.LogCallback
import com.gpxpoienricher.io.GpxDownloadsExporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MapsToGpxViewModel(app: Application) : AndroidViewModel(app) {

    private val _isRunning = MutableLiveData(false)
    val isRunning: LiveData<Boolean> = _isRunning

    private val _logLines = MutableLiveData<MutableList<String>>(mutableListOf())
    val logLines: LiveData<MutableList<String>> = _logLines

    private val _snackbar = MutableLiveData<String?>()
    val snackbar: LiveData<String?> = _snackbar

    private var job: Job? = null

    fun run(url: String, mode: String) {
        if (job?.isCompleted == false) return
        if (url.isBlank()) { _snackbar.value = "Enter a Google Maps URL"; return }

        job = viewModelScope.launch {
            _isRunning.value = true
            val logs = mutableListOf<String>()
            _logLines.value = logs

            fun log(msg: String) { logs.add(msg); _logLines.postValue(ArrayList(logs)) }

            try {
                withContext(Dispatchers.IO) {
                    val ctx = getApplication<Application>()
                    val outTmp = File.createTempFile("gpx_out", ".gpx", ctx.cacheDir)
                    try {
                        val resultJson = Python.getInstance().getModule("gpx_bridge").callAttr(
                            "maps_to_gpx",
                            url.trim(), outTmp.absolutePath, mode,
                            LogCallback(::log),
                        ).toString()
                        ensureActive()
                        val obj = org.json.JSONObject(resultJson)
                        val path = GpxDownloadsExporter.exportFile(
                            ctx, outTmp, obj.getString("output_basename"),
                        )
                        log("Saved to $path")
                        _snackbar.postValue("Saved to $path")
                    } finally {
                        outTmp.delete()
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
}
