package com.redemarket.ruptura

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/** Fonte direta de estoque (v1.0.10): o Felipe manda a exportação ABC
 *  do Consinco, o assistente gera a lista pronta e publica
 *  `estoque.json` na raiz do repositório; o app baixa ao abrir e
 *  aplica as quantidades ao catálogo local — gerente não importa
 *  arquivo e planilha nova não exige versão nova do app. Mesmo
 *  desenho do ofertas-clubes.json do ComparaPreco.
 *
 *  Contrato (docs/estoque.md):
 *    {"atualizadoEm": "2026-12-16T13:14:28-03:00",
 *     "produtos": {"65444": 3197, ...}}   // código interno -> qtd
 *  Só quem tem estoque entra; produto fora da lista fica SEM estoque
 *  (não mantém quantidade velha).
 *
 *  Regras de data: só aplica se o `atualizadoEm` remoto for mais novo
 *  que o estoque guardado (`estoque_atualizado_em` no catalogo_info).
 *  Importação manual grava essa chave com a data da planilha, então
 *  lista automática mais velha nunca sobrescreve importação manual
 *  mais nova. Falha de rede/parse = segue com o que tem, em silêncio. */
object EstoqueRemoto {

    private const val ESTOQUE_URL =
        "https://raw.githubusercontent.com/badalipe/RupturaApp/main/estoque.json"

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var emAndamento = false

    /** Baixa e aplica em thread de fundo, sem travar a tela.
     *  [aoAplicar] roda na thread principal só quando estoque novo
     *  foi aplicado (para a tela atualizar os textos). */
    fun verificar(context: Context, aoAplicar: () -> Unit = {}) {
        if (emAndamento) return
        emAndamento = true
        val appContext = context.applicationContext
        Thread {
            try {
                if (baixarEAplicar(appContext)) {
                    Handler(Looper.getMainLooper()).post { aoAplicar() }
                }
            } catch (_: Exception) {
                // Sem rede ou arquivo inválido: segue com o estoque atual.
            } finally {
                emAndamento = false
            }
        }.start()
    }

    private fun baixarEAplicar(context: Context): Boolean {
        val req = Request.Builder().url(ESTOQUE_URL)
            .header("User-Agent", "Ruptura/1.0 (estoque automatico)")
            // raw.githubusercontent cacheia ~5 min; sem isso o gerente
            // pode abrir logo após a publicação e ver a lista velha.
            .header("Cache-Control", "no-cache")
            .build()
        val corpo = http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return false
            resp.body?.string() ?: return false
        }
        val json = JSONObject(corpo)
        val atualizadoEm = json.optString("atualizadoEm", "")
        val produtosJson = json.optJSONObject("produtos") ?: return false
        val remotoMs = parseData(atualizadoEm) ?: return false
        if (produtosJson.length() == 0) return false

        val catalogo = CatalogoDb.abrir(context)
        val guardadoMs = parseData(catalogo.metaInfo()["estoque_atualizado_em"])
        if (guardadoMs != null && remotoMs <= guardadoMs) return false

        val quantidades = HashMap<String, String>()
        val chaves = produtosJson.keys()
        while (chaves.hasNext()) {
            val codigo = chaves.next().trim()
            if (codigo.isEmpty()) continue
            val valor = produtosJson.optDouble(codigo, Double.NaN)
            if (valor.isNaN()) continue
            quantidades[codigo] = canonico(valor)
        }
        if (quantidades.isEmpty()) return false
        return catalogo.aplicarEstoque(quantidades, atualizadoEm, "automatico") > 0
    }

    /** Forma canônica guardada no banco ("3197", "12.5", "-263"),
     *  igual à da importação manual — formatarEstoque exibe. */
    private fun canonico(valor: Double): String =
        if (valor == valor.toLong().toDouble()) {
            valor.toLong().toString()
        } else {
            valor.toString().trimEnd('0').trimEnd('.')
        }

    /** Aceita ISO com fuso ("2026-12-16T13:14:28-03:00"), ISO UTC
     *  ("...Z") e data pura ("2026-12-16", fim do dia em -03:00 —
     *  é a forma que a importação manual grava). Null = não parseou. */
    fun parseData(texto: String?): Long? {
        val limpo = texto?.trim().orEmpty()
        if (limpo.isEmpty()) return null
        val formatos = listOf(
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mmXXX"
        )
        for (formato in formatos) {
            try {
                val sdf = SimpleDateFormat(formato, Locale.US)
                sdf.isLenient = false
                return sdf.parse(limpo)?.time
            } catch (_: Exception) {
                // tenta o próximo formato
            }
        }
        return try {
            val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            sdf.isLenient = false
            sdf.timeZone = TimeZone.getTimeZone("GMT-03:00")
            // Data pura vale até o fim daquele dia: planilha gerada
            // hoje e importada na mão não perde para a lista
            // automática publicada mais cedo no mesmo dia.
            sdf.parse(limpo)?.time?.plus(24L * 60 * 60 * 1000 - 1)
        } catch (_: Exception) {
            null
        }
    }

    /** "16/12 13:14" a partir do ISO guardado, para os Ajustes.
     *  Devolve o texto original se não parsear. */
    fun formatarData(texto: String?): String? {
        val ms = parseData(texto) ?: return texto?.trim()?.ifEmpty { null }
        val sdf = SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR"))
        sdf.timeZone = TimeZone.getTimeZone("GMT-03:00")
        return sdf.format(java.util.Date(ms))
    }
}
