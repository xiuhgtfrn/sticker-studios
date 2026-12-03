package com.optimapc.stickerstudio

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.util.Base64
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private val defaultServerUrl = "http://100.98.101.6:3000/procesar"
    private val claveSecreta = "123456789"
    private val prefsName = "sticker_studio_prefs"
    private val keyServerUrl = "server_url"

    private var videoUri: Uri? = null
    private var nombreVideo: String = "video.mp4"
    private var ultimoWebpFile: File? = null
    private var ultimoMp3File: File? = null

    private lateinit var etServerUrl: EditText
    private lateinit var tvArchivoSeleccionado: TextView
    private lateinit var tvEstado: TextView
    private lateinit var rgModoAudio: RadioGroup
    private lateinit var btnConvertir: Button
    private lateinit var btnCompartirSticker: Button
    private lateinit var btnCompartirAudio: Button

    private val executor = Executors.newSingleThreadExecutor()

    private val selectorVideo = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
            }
            videoUri = uri
            nombreVideo = obtenerNombreArchivo(uri) ?: "video.mp4"
            tvArchivoSeleccionado.text = "Seleccionado: $nombreVideo"
            btnConvertir.isEnabled = true
            tvEstado.text = "Video listo. Pulsa Empezar conversión."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val prefs = getSharedPreferences(prefsName, MODE_PRIVATE)
        val urlGuardada = prefs.getString(keyServerUrl, defaultServerUrl) ?: defaultServerUrl

        etServerUrl = findViewById(R.id.etServerUrl)
        etServerUrl.setText(urlGuardada)

        val btnElegirVideo = findViewById<Button>(R.id.btnElegirVideo)
        tvArchivoSeleccionado = findViewById(R.id.tvArchivoSeleccionado)
        rgModoAudio = findViewById(R.id.rgModoAudio)
        btnConvertir = findViewById(R.id.btnConvertir)
        tvEstado = findViewById(R.id.tvEstado)
        btnCompartirSticker = findViewById(R.id.btnCompartirSticker)
        btnCompartirAudio = findViewById(R.id.btnCompartirAudio)

        btnElegirVideo.setOnClickListener {
            guardarUrl()
            selectorVideo.launch(arrayOf("video/*"))
        }

        btnConvertir.setOnClickListener {
            guardarUrl()
            val uriActual = videoUri ?: return@setOnClickListener
            val urlObjetivo = etServerUrl.text.toString().trim().ifEmpty { defaultServerUrl }
            val conAudio = rgModoAudio.checkedRadioButtonId == R.id.rbConAudio
            enviarAProcesar(urlObjetivo, uriActual, conAudio)
        }

        btnCompartirSticker.setOnClickListener {
            ultimoWebpFile?.let { compartirArchivo(it, "image/webp") }
        }

        btnCompartirAudio.setOnClickListener {
            ultimoMp3File?.let { compartirArchivo(it, "audio/mpeg") }
        }
    }

    private fun guardarUrl() {
        val urlActual = etServerUrl.text.toString().trim().ifEmpty { defaultServerUrl }
        getSharedPreferences(prefsName, MODE_PRIVATE)
            .edit()
            .putString(keyServerUrl, urlActual)
            .apply()
    }

    private fun obtenerNombreArchivo(uri: Uri): String? {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                return cursor.getString(idx)
            }
        }
        return null
    }

    private fun enviarAProcesar(urlObjetivo: String, uri: Uri, conAudio: Boolean) {
        btnConvertir.isEnabled = false
        btnCompartirSticker.visibility = View.GONE
        btnCompartirAudio.visibility = View.GONE
        ultimoMp3File = null

        tvEstado.text = if (conAudio) {
            "Enviando a $urlObjetivo (modo CON AUDIO)..."
        } else {
            "Enviando a $urlObjetivo (modo SIN AUDIO)..."
        }

        executor.execute {
            try {
                val bytesVideo = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw Exception("No se pudo leer el video seleccionado.")

                val boundary = "----OptimaBoundary${UUID.randomUUID()}"
                val lineEnd = "
"
                val twoHyphens = "--"

                val bodyOut = ByteArrayOutputStream()
                val dos = DataOutputStream(bodyOut)

                dos.writeBytes("$twoHyphens$boundary$lineEnd")
                dos.writeBytes("Content-Disposition: form-data; name="con_audio"$lineEnd$lineEnd")
                dos.writeBytes(if (conAudio) "true" else "false")
                dos.writeBytes(lineEnd)

                dos.writeBytes("$twoHyphens$boundary$lineEnd")
                dos.writeBytes(
                    "Content-Disposition: form-data; name="video"; filename="$nombreVideo"$lineEnd"
                )
                dos.writeBytes("Content-Type: video/mp4$lineEnd$lineEnd")
                dos.write(bytesVideo)
                dos.writeBytes(lineEnd)

                dos.writeBytes("$twoHyphens$boundary$twoHyphens$lineEnd")
                dos.flush()

                val conn = (URL(urlObjetivo).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 20000
                    readTimeout = 120000
                    doOutput = true
                    setRequestProperty("x-api-key", claveSecreta)
                    setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                }

                conn.outputStream.use { os ->
                    os.write(bodyOut.toByteArray())
                    os.flush()
                }

                val code = conn.responseCode
                val respuestaTexto = if (code in 200..299) {
                    conn.inputStream.bufferedReader().use { it.readText() }
                } else {
                    conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "Error HTTP $code"
                }
                conn.disconnect()

                if (code !in 200..299) {
                    throw Exception("Servidor ($code): $respuestaTexto")
                }

                val json = JSONObject(respuestaTexto)
                val stickerB64 = json.optString("sticker_b64", "")
                val audioB64 = json.optString("audio_b64", "")
                val tieneAudioReal = json.optBoolean("con_audio", false)

                if (stickerB64.isEmpty()) {
                    throw Exception("El servidor no devolvió sticker_b64.")
                }

                val carpetaSalida = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "StickerListo"
                )
                if (!carpetaSalida.exists()) carpetaSalida.mkdirs()

                val baseNombre = nombreVideo.substringBeforeLast(".", nombreVideo)
                val archivoWebp = File(carpetaSalida, "${baseNombre}_sticker.webp")
                FileOutputStream(archivoWebp).use { fos ->
                    fos.write(Base64.decode(stickerB64, Base64.DEFAULT))
                }
                ultimoWebpFile = archivoWebp

                var mostrarBotonAudio = false
                var textoAudio = "Audio omitido (modo Sin audio)"

                if (conAudio) {
                    if (tieneAudioReal && audioB64.isNotEmpty()) {
                        val archivoMp3 = File(carpetaSalida, "${baseNombre}_audio.mp3")
                        FileOutputStream(archivoMp3).use { fos ->
                            fos.write(Base64.decode(audioB64, Base64.DEFAULT))
                        }
                        ultimoMp3File = archivoMp3
                        mostrarBotonAudio = true
                        textoAudio = "Audio guardado: ${archivoMp3.name}"
                    } else {
                        textoAudio = "El video no tenía pista de audio"
                    }
                }

                runOnUiThread {
                    tvEstado.text = "Listo.
Sticker: ${archivoWebp.name}
$textoAudio"
                    btnCompartirSticker.visibility = View.VISIBLE
                    btnCompartirAudio.visibility = if (mostrarBotonAudio) View.VISIBLE else View.GONE
                    btnConvertir.isEnabled = true
                }
            } catch (e: Exception) {
                runOnUiThread {
                    tvEstado.text = "Error: ${e.message}"
                    btnConvertir.isEnabled = true
                }
            }
        }
    }

    private fun compartirArchivo(archivo: File, mimeType: String) {
        val uriCompartir = FileProvider.getUriForFile(
            this,
            "${applicationContext.packageName}.fileprovider",
            archivo
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uriCompartir)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Compartir"))
    }
}
