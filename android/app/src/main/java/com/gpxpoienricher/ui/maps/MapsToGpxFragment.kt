package com.gpxpoienricher.ui.maps

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import com.google.android.material.snackbar.Snackbar
import com.gpxpoienricher.data.GuiStatePreferences
import com.gpxpoienricher.databinding.FragmentMapsToGpxBinding
import com.gpxpoienricher.io.DownloadsPermission

class MapsToGpxFragment : Fragment() {

    private var _binding: FragmentMapsToGpxBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MapsToGpxViewModel by viewModels()

    private val downloadsPermission = DownloadsPermission(this)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentMapsToGpxBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val ctx = requireContext()
        binding.editUrl.setText(GuiStatePreferences.readMapsUrl(ctx))
        when (GuiStatePreferences.readMapsMode(ctx)) {
            "cycling" -> binding.radioGroupMode.check(binding.radioCycling.id)
            "walking" -> binding.radioGroupMode.check(binding.radioWalking.id)
            else -> binding.radioGroupMode.check(binding.radioDriving.id)
        }

        viewModel.isRunning.observe(viewLifecycleOwner) { running ->
            binding.btnRun.isEnabled = !running
            binding.btnCancel.isEnabled = running
            binding.progressBar.visibility = if (running) View.VISIBLE else View.GONE
        }

        viewModel.logLines.observe(viewLifecycleOwner) { lines ->
            val b = _binding ?: return@observe
            b.logOutput.text = lines.joinToString("\n")
            b.logScroll.post {
                _binding?.logScroll?.fullScroll(View.FOCUS_DOWN)
            }
        }

        viewModel.snackbar.observe(viewLifecycleOwner) { msg ->
            msg?.let {
                Snackbar.make(binding.root, it, Snackbar.LENGTH_LONG).show()
                viewModel.clearSnackbar()
            }
        }

        binding.btnRun.setOnClickListener {
            val url = binding.editUrl.text?.toString() ?: ""
            val mode = when (binding.radioGroupMode.checkedRadioButtonId) {
                binding.radioCycling.id -> "cycling"
                binding.radioWalking.id -> "walking"
                else -> "driving"
            }
            downloadsPermission.run { viewModel.run(url, mode) }
        }

        binding.btnCancel.setOnClickListener { viewModel.cancel() }
    }

    override fun onStop() {
        val b = _binding
        if (b != null) {
            val mode = when (b.radioGroupMode.checkedRadioButtonId) {
                b.radioCycling.id -> "cycling"
                b.radioWalking.id -> "walking"
                else -> "driving"
            }
            GuiStatePreferences.writeMaps(
                requireContext(),
                b.editUrl.text?.toString() ?: "",
                mode,
            )
        }
        super.onStop()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
