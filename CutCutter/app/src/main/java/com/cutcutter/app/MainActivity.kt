package com.cutcutter.app

import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.widget.MediaController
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
import java.io.FileInputStream
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private var selectedVideo: Uri? = null
    private var transformer: Transformer? = null
    private var exporting = false
    private var videoDurationSeconds = 0

    private val videoPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
                // Some document providers grant only temporary access; keep using the returned URI.
            }
            loadVideo(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        val controller = MediaController(this)
        controller.setAnchorView(binding.videoPreview)
        binding.videoPreview.setMediaController(controller)
        binding.btnStartCut.setOnClickListener { videoPicker.launch(arrayOf("video/*")) }
        binding.btnExport.setOnClickListener { exportTrimmedVideo() }
        binding.btnExport.isEnabled = false
        binding.tvStatus.text = getString(R.string.status_ready)
    }

    private fun loadVideo(uri: Uri) {
        selectedVideo = uri
        binding.btnExport.isEnabled = false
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
            binding.btnExport.isEnabled = false
            binding.tvStatus.text = getString(R.string.error_preview)
            true
        }
        binding.videoPreview.setVideoURI(uri)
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

        val outputDir = File(cacheDir, "exports").apply { mkdirs() }
        val output = File(outputDir, "cut_" + System.nanoTime() + ".mp4")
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
                try {
                    val savedUri = publishToGallery(output)
                    output.delete()
                    exporting = false
                    binding.btnExport.isEnabled = true
                    binding.tvStatus.text = getString(R.string.status_export_complete)
                    Toast.makeText(this@MainActivity, R.string.status_export_toast, Toast.LENGTH_LONG).show()
                } catch (error: Exception) {
                    exporting = false
                    binding.btnExport.isEnabled = true
                    binding.tvStatus.text = getString(R.string.error_save_failed, error.localizedMessage ?: "Unknown error")
                }
            }

            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                exporting = false
                binding.btnExport.isEnabled = true
                output.delete()
                binding.tvStatus.text = getString(R.string.error_export_failed, exportException.localizedMessage ?: exportException.errorCodeName)
            }
        }
        transformer = Transformer.Builder(this).addListener(listener).build()
        try {
            transformer?.start(EditedMediaItem.Builder(mediaItem).build(), output.absolutePath)
        } catch (error: Exception) {
            exporting = false
            binding.btnExport.isEnabled = true
            output.delete()
            binding.tvStatus.text = getString(R.string.error_export_failed, error.localizedMessage ?: "Unknown error")
        }
    }

    private fun publishToGallery(source: File): Uri {
        val name = "CutCutter_" + System.currentTimeMillis() + ".mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/CutCutter")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val destination = contentResolver.insert(collection, values)
            ?: throw IllegalStateException(getString(R.string.error_gallery_unavailable))
        try {
            contentResolver.openOutputStream(destination, "w")?.use { output ->
                FileInputStream(source).use { input -> input.copyTo(output) }
            } ?: throw IllegalStateException(getString(R.string.error_gallery_unavailable))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val ready = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                contentResolver.update(destination, ready, null, null)
            }
            return destination
        } catch (error: Exception) {
            contentResolver.delete(destination, null, null)
            throw error
        }
    }

    private fun formatTime(seconds: Int): String =
        String.format(Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60)

    override fun onDestroy() {
        if (exporting) transformer?.cancel()
        super.onDestroy()
    }
}
