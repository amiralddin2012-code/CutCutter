package com.cutcutter.app

import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.cutcutter.app.databinding.ActivityMainBinding
import java.io.File
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private var selectedVideo: Uri? = null
    private var transformer: Transformer? = null
    private var exporting = false
    private var videoDurationSeconds = 0

    private val videoPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) loadVideo(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.btnStartCut.setOnClickListener { videoPicker.launch(arrayOf("video/*")) }
        binding.btnExport.setOnClickListener { exportTrimmedVideo() }
        binding.btnExport.isEnabled = false
        binding.tvStatus.text = getString(R.string.status_ready)
    }

    private fun loadVideo(uri: Uri) {
        selectedVideo = uri
        binding.videoPreview.setOnPreparedListener { player ->
            player.isLooping = false
            videoDurationSeconds = (player.duration / 1000).coerceAtLeast(1)
            binding.etStartSeconds.setText("0")
            binding.etEndSeconds.setText(videoDurationSeconds.toString())
            binding.tvDuration.text = getString(R.string.video_duration, formatTime(videoDurationSeconds))
            binding.btnExport.isEnabled = true
            binding.tvStatus.text = getString(R.string.status_video_loaded)
        }
        binding.videoPreview.setOnErrorListener { _, _, _ ->
            binding.tvStatus.text = getString(R.string.error_preview)
            true
        }
        binding.videoPreview.setVideoURI(uri)
        binding.videoPreview.start()
        binding.videoPreview.pause()
        binding.btnStartCut.text = getString(R.string.action_choose_another)
    }

    private fun exportTrimmedVideo() {
        val uri = selectedVideo ?: return
        if (exporting) return
        val startSeconds = binding.etStartSeconds.text.toString().toLongOrNull()
        val endSeconds = binding.etEndSeconds.text.toString().toLongOrNull()
        if (startSeconds == null || endSeconds == null || startSeconds < 0 ||
            endSeconds <= startSeconds || endSeconds > videoDurationSeconds
        ) {
            binding.tvStatus.text = getString(R.string.error_invalid_range)
            return
        }

        val outputDir = getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: filesDir
        val cutDir = File(outputDir, "CutCutter").apply { mkdirs() }
        val output = File(cutDir, "cut_" + System.nanoTime() + ".mp4")
        val mediaItem = MediaItem.Builder()
            .setUri(uri)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(startSeconds * 1000L)
                    .setEndPositionMs(endSeconds * 1000L)
                    .build()
            )
            .build()

        exporting = true
        binding.btnExport.isEnabled = false
        binding.tvStatus.text = getString(R.string.status_exporting)
        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                exporting = false
                binding.btnExport.isEnabled = true
                binding.tvStatus.text = getString(R.string.status_export_complete, output.absolutePath)
                Toast.makeText(this@MainActivity, R.string.status_export_toast, Toast.LENGTH_LONG).show()
            }

            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                exporting = false
                binding.btnExport.isEnabled = true
                if (output.exists()) output.delete()
                binding.tvStatus.text = getString(R.string.error_export_failed, exportException.localizedMessage ?: exportException.errorCodeName)
            }
        }
        transformer = Transformer.Builder(this).addListener(listener).build()
        try {
            transformer?.start(EditedMediaItem.Builder(mediaItem).build(), output.absolutePath)
        } catch (error: Exception) {
            exporting = false
            binding.btnExport.isEnabled = true
            if (output.exists()) output.delete()
            binding.tvStatus.text = getString(R.string.error_export_failed, error.localizedMessage ?: "Unknown error")
        }
    }

    private fun formatTime(seconds: Int): String =
        String.format(Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60)

    override fun onDestroy() {
        if (exporting) transformer?.cancel()
        super.onDestroy()
    }
}
