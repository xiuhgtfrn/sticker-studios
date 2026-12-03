package com.optimapc.stickerstudio

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private lateinit var etServerUrl: EditText
    private lateinit var btnElegirVideo: Button
    private lateinit var tvArchivoSeleccionado: TextView
    private lateinit var rgModoAudio: RadioGroup
    private lateinit var rbConAudio: RadioButton
    private lateinit var rbSinAudio: RadioButton
    private lateinit var btnConvertir: Button
    private lateinit var tvEstado: TextView
    private lateinit var btnCompartirSticker: Button
    private lateinit var btnCompartirAudio: Button

    private var videoUri: Uri? = null
    private var webpFile: File? = null
    private var mp3File: File? = null

    private val defaultServerUrl = "http://100.98.101.6:3000/procesar"
    private val claveSecreta = "123456789"
    private val prefsName = "StickerStudioPrefs"
    private val keyServerUrl = "server_url"

    private val client = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private val pickVideoLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            videoUri = uri
            tvArchivoSeleccionado.text = "Video listo para enviar"
            tvArchivoSeleccionado.setTextColor(Color.parseColor("#E2E8F0"))
            btnConvertir.isEnabled = true
            ocultarBotonesCompartir()
            tvEstado.text = "Estado: video seleccionado"
            tvEstado.setTextColor(Color.parseColor("#93C5FD"))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etServerUrl = findViewById(R.id.etServerUrl)
        btnElegirVideo = findViewById(R.id.btnElegirVideo)
        tvArchivoSeleccionado = findViewById(R.id.tvArchivoSeleccionado)
        rgModoAudio = findViewById(R.id.rgModoAudio)
        rbConAudio = findViewById(R.id.rbConAudio)
        rbSinAudio = findViewById(R.id.rbSinAudio)
        btnConvertir = findViewById(R.id.btnConvertir)
        tvEstado = findViewById(R.id.tvEstado)
        btnCompartirSticker = findViewById(R.id.btnCompartirSticker)
        btnCompartirAudio = findViewById(R.id.btnCompartirAudio)

        val prefs = getSharedPreferences(prefsName, MODE_PRIVATE)
        val savedUrl = prefs.getString(keyServerUrl, defaultServerUrl) ?: defaultServerUrl
        etServerUrl.setText(savedUrl)

        btnElegirVideo.setOnClickListener {
            guardarUrlActual()
            pickVideoLauncher.launch("video/*")
        }

        btnConvertir.setOnClickListener {
            val uri = videoUri
            if (uri == null) {
                Toast.makeText(this, "Selecciona un video primero", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val url = etServerUrl.text.toString().trim()
            if (url.isEmpty()) {
                Toast.makeText(this, "Ingresa la URL del servidor", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            guardarUrlActual()
            iniciarConversion(uri, url)
        }

        btnCompartirSticker.setOnClickListener {
            webpFile?.let { compartirArchivo(it, "image/webp") }
        }

        btnCompartirAudio.setOnClickListener {
            mp3File?.let { compartirArchivo(it, "audio/mpeg") }
        }
    }

    private fun guardarUrlActual() {
        val url = etServerUrl.text.toString().trim().ifEmpty { defaultServerUrl }
        getSharedPreferences(prefsName, MODE_PRIVATE)
            .edit()
            .putString(keyServerUrl, url)
            .apply()
    }

    private fun ocultarBotonesCompartir() {
        btnCompartirSticker.visibility = View.GONE
        btnCompartirAudio.visibility = View.GONE
        webpFile = null
        mp3File = null
    }

    private fun iniciarConversion(uri: Uri, url: String) {
        btnElegirVideo.isEnabled = false
        btnConvertir.isEnabled = false
        ocultarBotonesCompartir()
        tvEstado.text = "Estado: preparando video y enviando..."
        tvEstado.setTextColor(Color.parseColor("#FBBF24"))

        Thread {
            try {
                val tempVideo = File(cacheDir, "input_video.mp4")
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempVideo).use { output ->
                        input.copyTo(output)
                    }
                } ?: throw IOException("No se pudo leer el video seleccionado")

                val modo = if (rbConAudio.isChecked) "con_audio" else "sin_audio"

                val requestBody = MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("modo", modo)
                    .addFormDataPart(
                        "video",
                        "video.mp4",
                        tempVideo.asRequestBody("video/*".toMediaTypeOrNull())
                    )
                    .build()

                val request = Request.Builder()
                    .url(url)
                    .addHeader("X-Clave-Secreta", claveSecreta)
                    .post(requestBody)
                    .build()

                runOnUiThread {
                    tvEstado.text = "Estado: procesando en la PC..."
                }

                client.newCall(request).enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        runOnUiThread {
                            btnElegirVideo.isEnabled = true
                            btnConvertir.isEnabled = true
                            tvEstado.text = "Error de conexión: ${e.message}"
                            tvEstado.setTextColor(Color.parseColor("#F87171"))
                        }
                    }

                    override fun onResponse(call: Call, response: Response) {
                        response.use { res ->
                            val bodyStr = res.body?.string().orEmpty()
                            if (!res.isSuccessful) {
                                runOnUiThread {
                                    btnElegirVideo.isEnabled = true
                                    btnConvertir.isEnabled = true
                                    tvEstado.text = "Error del servidor (${res.code}): $bodyStr"
                                    tvEstado.setTextColor(Color.parseColor("#F87171"))
                                }
                                return
                            }

                            try {
                                val json = JSONObject(bodyStr)
                                val webpUrl = json.optString("webp_url", "")
                                val mp3Url = json.optString("mp3_url", "")
                                val baseUrl = extraerBaseUrl(url)

                                val outDir = File(cacheDir, "resultados").apply { mkdirs() }

                                if (webpUrl.isNotEmpty()) {
                                    val fullWebpUrl = resolverUrl(baseUrl, webpUrl)
                                    val targetWebp = File(outDir, "sticker_animado.webp")
                                    descargarArchivo(fullWebpUrl, targetWebp)
                                    webpFile = targetWebp
                                }

                                if (modo == "con_audio" && mp3Url.isNotEmpty()) {
                                    val fullMp3Url = resolverUrl(baseUrl, mp3Url)
                                    val targetMp3 = File(outDir, "audio_extraido.mp3")
                                    descargarArchivo(fullMp3Url, targetMp3)
                                    mp3File = targetMp3
                                }

                                runOnUiThread {
                                    btnElegirVideo.isEnabled = true
                                    btnConvertir.isEnabled = true
                                    tvEstado.text = "Estado: conversión lista"
                                    tvEstado.setTextColor(Color.parseColor("#34D399"))
                                    if (webpFile != null) {
                                        btnCompartirSticker.visibility = View.VISIBLE
                                    }
                                    if (mp3File != null) {
                                        btnCompartirAudio.visibility = View.VISIBLE
                                    }
                                }
                            } catch (ex: Exception) {
                                runOnUiThread {
                                    btnElegirVideo.isEnabled = true
                                    btnConvertir.isEnabled = true
                                    tvEstado.text = "Error leyendo respuesta: ${ex.message}"
                                    tvEstado.setTextColor(Color.parseColor("#F87171"))
                                }
                            }
                        }
                    }
                })
            } catch (ex: Exception) {
                runOnUiThread {
                    btnElegirVideo.isEnabled = true
                    btnConvertir.isEnabled = true
                    tvEstado.text = "Error al preparar archivo: ${ex.message}"
                    tvEstado.setTextColor(Color.parseColor("#F87171"))
                }
            }
        }.start()
    }

    private fun extraerBaseUrl(fullUrl: String): String {
        val idx = fullUrl.indexOf("/procesar")
        return if (idx > 0) fullUrl.substring(0, idx) else fullUrl.trimEnd('/')
    }

    private fun resolverUrl(baseUrl: String, pathOrUrl: String): String {
        return if (pathOrUrl.startsWith("http://") || pathOrUrl.startsWith("https://")) {
            pathOrUrl
        } else {
            val cleanPath = if (pathOrUrl.startsWith("/")) pathOrUrl else "/$pathOrUrl"
            "$baseUrl$cleanPath"
        }
    }

    @Throws(IOException::class)
    private fun descargarArchivo(fileUrl: String, destino: File) {
        val req = Request.Builder()
            .url(fileUrl)
            .addHeader("X-Clave-Secreta", claveSecreta)
            .build()

        client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                throw IOException("Fallo descargando archivo (${res.code})")
            }
            val bytes = res.body?.bytes() ?: throw IOException("Respuesta vacía al descargar")
            FileOutputStream(destino).use { fos ->
                fos.write(bytes)
            }
        }
    }

    private fun compartirArchivo(file: File, mimeType: String) {
        val uri = FileProvider.getUriForFile(
            this,
            "${applicationContext.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Compartir archivo"))
    }
}
