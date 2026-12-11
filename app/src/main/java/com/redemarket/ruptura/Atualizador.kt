package com.redemarket.ruptura

import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Atualização dentro do app (mesmo fluxo do ComparaPreço): verifica o
 *  version.json no GitHub; se houver versão maior, mostra a tela de
 *  atualização (obrigatória quando force=true), baixa o APK com OkHttp
 *  e abre o instalador. Sem rede ou sem resposta, o app segue normal.
 *  O download falha com retry automático (até 8x, a cada 30 s) e o
 *  botão "Continuar sem atualizar" aparece já durante as tentativas,
 *  para o app nunca ficar travado por um link quebrado. */
object Atualizador {

    private var verificacaoFeita = false
    private var ignoradaNestaSessao = false
    private var dialog: AlertDialog? = null
    private var tentativas = 0
    private val pool = Executors.newSingleThreadExecutor()

    /** Verifica uma vez por sessão. `aoNaoEncontrar` é chamado (na UI)
     *  quando não há atualização — usado pelo botão de Ajustes. */
    fun verificar(activity: AppCompatActivity, aoNaoEncontrar: (() -> Unit)? = null) {
        if (verificacaoFeita || ignoradaNestaSessao) {
            if (verificacaoFeita) aoNaoEncontrar?.let { activity.runOnUiThread(it) }
            return
        }
        verificacaoFeita = true
        pool.execute {
            val info = UpdateChecker.check()
            if (info == null || info.versionCode <= BuildConfig.VERSION_CODE) {
                aoNaoEncontrar?.let { activity.runOnUiThread(it) }
                return@execute
            }
            activity.runOnUiThread { mostrarAtualizacao(activity, info) }
        }
    }

    fun descartar() {
        dialog?.dismiss()
        dialog = null
    }

    private fun mostrarAtualizacao(activity: AppCompatActivity, info: UpdateInfo) {
        if (activity.isFinishing || dialog?.isShowing == true) return
        tentativas = 0
        val densidade = activity.resources.displayMetrics.density
        val layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (24 * densidade).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        val novidades = if (info.notes.isNotBlank()) info.notes
        else "Uma nova versão do Ruptura está disponível."
        val txtStatus = TextView(activity).apply {
            text = "Versão instalada: ${BuildConfig.VERSION_NAME} → Nova versão: ${info.versionName}\n\n$novidades"
            textSize = 16f
        }
        val progresso = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            params.topMargin = (16 * densidade).toInt()
            layoutParams = params
        }
        val btnAcao = Button(activity).apply { text = "Baixar e instalar" }
        val btnDepois = Button(activity).apply {
            text = "Depois"
            visibility = if (info.force) View.GONE else View.VISIBLE
        }
        val btnContinuar = Button(activity).apply {
            text = "Continuar sem atualizar"
            visibility = View.GONE
        }
        layout.addView(txtStatus)
        layout.addView(progresso)
        layout.addView(btnAcao)
        layout.addView(btnDepois)
        layout.addView(btnContinuar)
        val d = AlertDialog.Builder(activity)
            .setTitle("Nova versão ${info.versionName} disponível")
            .setView(layout)
            .setCancelable(false)
            .create()
        dialog = d
        btnAcao.setOnClickListener {
            val arquivo = arquivoApk(activity, info)
            if (arquivo.exists() && arquivo.length() > 0) {
                instalarApk(activity, info, txtStatus, progresso, btnAcao, btnContinuar)
            } else {
                iniciarDownload(activity, info, txtStatus, progresso, btnAcao, btnContinuar)
            }
        }
        btnDepois.setOnClickListener {
            ignoradaNestaSessao = true
            d.dismiss()
        }
        btnContinuar.setOnClickListener {
            ignoradaNestaSessao = true
            d.dismiss()
        }
        d.show()
    }

    private fun arquivoApk(activity: AppCompatActivity, info: UpdateInfo): File {
        val dir = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: activity.cacheDir
        return File(dir, "Ruptura-${info.versionName}.apk")
    }

    private fun iniciarDownload(
        activity: AppCompatActivity,
        info: UpdateInfo,
        txtStatus: TextView,
        progresso: ProgressBar,
        btnAcao: Button,
        btnContinuar: Button
    ) {
        tentativas++
        arquivoApk(activity, info).delete()
        txtStatus.text = "Baixando atualização..."
        progresso.visibility = View.VISIBLE
        progresso.progress = 0
        btnAcao.isEnabled = false
        btnContinuar.visibility = View.VISIBLE
        pool.execute {
            val erro = baixarApkOkHttp(activity, info, arquivoApk(activity, info)) { baixado, total ->
                activity.runOnUiThread {
                    if (dialog?.isShowing == true && total > 0) {
                        val pct = (baixado * 100 / total).toInt()
                        progresso.progress = pct
                        txtStatus.text = "Baixando atualização... $pct%"
                    }
                }
            }
            activity.runOnUiThread {
                if (dialog?.isShowing != true || activity.isFinishing) return@runOnUiThread
                val arquivo = arquivoApk(activity, info)
                if (erro == null && arquivo.exists() && arquivo.length() > 0) {
                    instalarApk(activity, info, txtStatus, progresso, btnAcao, btnContinuar)
                } else {
                    val motivo = erro?.message?.take(80)
                    tentarNovamenteOuFalhar(activity, info, txtStatus, progresso, btnAcao, btnContinuar, motivo)
                }
            }
        }
    }

    private fun baixarApkOkHttp(
        activity: AppCompatActivity,
        info: UpdateInfo,
        destino: File,
        onProgress: (baixado: Long, total: Long) -> Unit
    ): Throwable? {
        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(DOWNLOAD_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
        return try {
            val req = Request.Builder().url(info.apkUrl)
                .header("User-Agent", "Ruptura/${BuildConfig.VERSION_NAME} (atualizacao)")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return IOException("HTTP ${resp.code}")
                val body = resp.body ?: return IOException("Resposta vazia")
                val total = body.contentLength()
                var baixado = 0L
                body.byteStream().use { input ->
                    FileOutputStream(destino).use { output ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val lidos = input.read(buf)
                            if (lidos < 0) break
                            output.write(buf, 0, lidos)
                            baixado += lidos
                            onProgress(baixado, total)
                        }
                        output.flush()
                    }
                }
                if (total > 0 && baixado != total) return IOException("Download incompleto ($baixado de $total bytes)")
                null
            }
        } catch (e: Exception) {
            runCatching { destino.delete() }
            e
        }
    }

    private fun instalarApk(
        activity: AppCompatActivity,
        info: UpdateInfo,
        txtStatus: TextView,
        progresso: ProgressBar,
        btnAcao: Button,
        btnContinuar: Button
    ) {
        val arquivo = arquivoApk(activity, info)
        if (!arquivo.exists() || arquivo.length() == 0L) {
            tentarNovamenteOuFalhar(activity, info, txtStatus, progresso, btnAcao, btnContinuar)
            return
        }
        val podeInstalar = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O ||
            activity.packageManager.canRequestPackageInstalls()
        if (!podeInstalar) {
            txtStatus.text = "Para instalar, ative \"Permitir desta fonte\" nas configurações que vão abrir e depois toque em \"Instalar\" novamente."
            btnAcao.text = "Instalar"
            btnAcao.isEnabled = true
            activity.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}")
                )
            )
            return
        }
        val uri = FileProvider.getUriForFile(
            activity, "${activity.applicationContext.packageName}.fileprovider", arquivo
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        txtStatus.text = "Download concluído. Confirme a instalação na tela do sistema."
        btnAcao.text = "Instalar"
        btnAcao.isEnabled = true
        btnAcao.setOnClickListener { activity.startActivity(intent) }
        activity.startActivity(intent)
    }

    private fun tentarNovamenteOuFalhar(
        activity: AppCompatActivity,
        info: UpdateInfo,
        txtStatus: TextView,
        progresso: ProgressBar,
        btnAcao: Button,
        btnContinuar: Button,
        motivo: String? = null
    ) {
        if (tentativas < MAX_TENTATIVAS_DOWNLOAD && dialog?.isShowing == true) {
            val proxima = tentativas + 1
            val detalhe = if (!motivo.isNullOrBlank()) " ($motivo)" else ""
            txtStatus.text = "O download falhou$detalhe. Tentando baixar novamente em 30 segundos (tentativa $proxima de $MAX_TENTATIVAS_DOWNLOAD)..."
            progresso.visibility = View.GONE
            btnAcao.text = "Tentando baixar novamente..."
            btnAcao.isEnabled = false
            btnContinuar.visibility = View.VISIBLE
            Handler(Looper.getMainLooper()).postDelayed({
                if (dialog?.isShowing == true && !activity.isFinishing) {
                    iniciarDownload(activity, info, txtStatus, progresso, btnAcao, btnContinuar)
                }
            }, INTERVALO_TENTATIVA_DOWNLOAD_MS)
        } else {
            falhouDownload(activity, info, txtStatus, progresso, btnAcao, btnContinuar)
        }
    }

    private fun falhouDownload(
        activity: AppCompatActivity,
        info: UpdateInfo,
        txtStatus: TextView,
        progresso: ProgressBar,
        btnAcao: Button,
        btnContinuar: Button
    ) {
        txtStatus.text = "Não consegui baixar a atualização. Verifique a internet e tente de novo."
        progresso.visibility = View.GONE
        btnAcao.text = "Tentar de novo"
        btnAcao.isEnabled = true
        btnAcao.setOnClickListener {
            tentativas = 0
            iniciarDownload(activity, info, txtStatus, progresso, btnAcao, btnContinuar)
        }
        btnContinuar.visibility = View.VISIBLE
    }

    private const val MAX_TENTATIVAS_DOWNLOAD = 8
    private const val INTERVALO_TENTATIVA_DOWNLOAD_MS = 30_000L
    private const val DOWNLOAD_READ_TIMEOUT_MS = 20_000L
}
