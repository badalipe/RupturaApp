package com.redemarket.ruptura

import android.content.Context
import android.os.Build
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Registro de uso para o painel do Felipe (v1.0.8).
 *
 *  Mesmo desenho do Painel de Uso do ComparaPreco, sem SDK do Firebase:
 *  um PATCH HTTPS direto na API REST do Firestore, na coleção
 *  ruptura_installs do projeto comparapreco-app, um documento por
 *  aparelho (id = installId gerado aqui). Só vão 5 campos — primeira
 *  abertura, última abertura, versão, código da versão e modelo do
 *  aparelho. Sem nome, sem e-mail, sem localização.
 *
 *  A chave abaixo é a chave web pública do projeto (a mesma que já está
 *  na página pública do painel do ComparaPreco); quem protege os dados
 *  são as regras do Firestore: o app escreve sem login, mas só o e-mail
 *  do Felipe consegue ler.
 *
 *  Dispara da MainActivity.onCreate, em thread de fundo, no máximo a
 *  cada 6 horas ou quando a versão muda. Qualquer falha é silenciosa:
 *  não trava a abertura nem mostra nada na tela. */
object RegistroUso {

    private const val API_KEY = "AIzaSyBMXjpY6uLSLS3ZlQs69bvkwlG8c98AjC8"
    private const val COLECAO = "ruptura_installs"
    private const val INTERVALO_MS = 6L * 60L * 60L * 1000L

    private val cliente = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    fun registrar(context: Context) {
        val appContext = context.applicationContext
        Thread {
            runCatching { enviarSePreciso(appContext) }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun enviarSePreciso(context: Context) {
        val prefs = context.getSharedPreferences("usage", Context.MODE_PRIVATE)
        val agora = System.currentTimeMillis()
        val versao = BuildConfig.VERSION_NAME

        var installId = prefs.getString("installId", null)
        var firstSeen = prefs.getLong("firstSeen", 0L)
        if (installId.isNullOrEmpty() || firstSeen == 0L) {
            installId = UUID.randomUUID().toString()
            firstSeen = agora
            // commit (não apply): se o app fechar logo em seguida, o
            // installId não pode se perder, senão o aparelho vira dois
            // documentos no painel.
            prefs.edit()
                .putString("installId", installId)
                .putLong("firstSeen", firstSeen)
                .commit()
        }

        val lastSent = prefs.getLong("lastSent", 0L)
        val lastVersion = prefs.getString("lastVersion", null)
        val venceuIntervalo = agora - lastSent >= INTERVALO_MS
        if (!venceuIntervalo && lastVersion == versao) return

        val modelo = (Build.MODEL ?: "").trim().ifEmpty { "desconhecido" }.take(99)
        val corpo = JSONObject().put(
            "fields",
            JSONObject()
                .put("firstSeen", JSONObject().put("timestampValue", isoUtc(firstSeen)))
                .put("lastSeen", JSONObject().put("timestampValue", isoUtc(agora)))
                .put("version", JSONObject().put("stringValue", versao))
                .put(
                    "versionCode",
                    JSONObject().put("integerValue", BuildConfig.VERSION_CODE.toString())
                )
                .put("model", JSONObject().put("stringValue", modelo))
        ).toString()

        val campos = listOf("firstSeen", "lastSeen", "version", "versionCode", "model")
        val mascara = campos.joinToString("&") { "updateMask.fieldPaths=$it" }
        val url = "https://firestore.googleapis.com/v1/projects/comparapreco-app" +
            "/databases/(default)/documents/$COLECAO/$installId?key=$API_KEY&$mascara"

        val requisicao = Request.Builder()
            .url(url)
            .patch(corpo.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        cliente.newCall(requisicao).execute().use { resposta ->
            if (resposta.isSuccessful) {
                prefs.edit()
                    .putLong("lastSent", agora)
                    .putString("lastVersion", versao)
                    .apply()
            }
            // Sem sucesso (sem rede, regras ainda não publicadas etc.):
            // nada é gravado e a próxima abertura tenta de novo.
        }
    }

    /** Timestamp no formato que a API REST do Firestore aceita
     *  (ISO-8601 em UTC, ex.: 2026-12-11T15:58:00.000Z). */
    private fun isoUtc(millis: Long): String {
        val formato = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        formato.timeZone = TimeZone.getTimeZone("UTC")
        return formato.format(Date(millis))
    }
}
