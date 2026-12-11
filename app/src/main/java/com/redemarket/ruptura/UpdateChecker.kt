package com.redemarket.ruptura

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Versão mais recente publicada no GitHub (arquivo version.json na main).
 *  Igual ao UpdateChecker do ComparaPreço, apontando para o repositório
 *  deste app. O app compara versionCode com o instalado e, se houver
 *  versão maior, oferece ou força a atualização.
 *
 *  ATENÇÃO: o repositório ainda não existe (a publicação é um passo
 *  futuro). Enquanto não existir, check() devolve null e o app abre
 *  normalmente — nada trava e nada é baixado. */
data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val force: Boolean,
    val notes: String
)

object UpdateChecker {
    private const val VERSION_URL =
        "https://raw.githubusercontent.com/badalipe/RupturaApp/main/version.json"

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    /** Devolve a atualização disponível, ou null se já está na última
     *  versão, se o arquivo não foi encontrado ou se não há rede. Nunca
     *  joga exceção: sem resposta, o app segue normal. */
    fun check(): UpdateInfo? {
        return try {
            val req = Request.Builder().url(VERSION_URL)
                .header("User-Agent", "Ruptura/1.0 (verificacao de versao)").build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                val json = JSONObject(body)
                UpdateInfo(
                    versionCode = json.optInt("versionCode", 0),
                    versionName = json.optString("versionName", ""),
                    apkUrl = json.optString("apkUrl", ""),
                    force = json.optBoolean("force", false),
                    notes = json.optString("notes", "")
                ).takeIf { it.versionCode > 0 && it.apkUrl.isNotBlank() }
            }
        } catch (_: Exception) {
            null
        }
    }
}
