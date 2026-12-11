package com.redemarket.ruptura

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/** Rascunho da ruptura em andamento (RF10): salvo automaticamente a cada
 *  mudança e devolvido intacto ao reabrir o app (T6). Mesmo padrão do
 *  HistoricoStore do ComparaPreço: a lista vive em memória e a gravação
 *  em disco roda num executor de segundo plano. */
class RascunhoStore(context: Context) {
    private val prefs = context.getSharedPreferences("rascunho_ruptura", Context.MODE_PRIVATE)
    private val escritor = Executors.newSingleThreadExecutor()
    private val lock = Any()

    @Volatile
    private var cache: List<ItemRuptura>? = null

    @Volatile
    var loja: String = ""
        private set

    @Volatile
    var criadoEm: Long = 0L
        private set

    fun itens(): List<ItemRuptura> {
        cache?.let { return it }
        synchronized(lock) {
            cache?.let { return it }
            val lista = lerDoDisco()
            cache = lista
            return lista
        }
    }

    fun salvar(novaLoja: String, novaLista: List<ItemRuptura>) {
        val retrato: List<ItemRuptura>
        synchronized(lock) {
            if (criadoEm == 0L) criadoEm = System.currentTimeMillis()
            loja = novaLoja
            cache = novaLista.toList()
            retrato = novaLista.toList()
        }
        escritor.execute { salvarNoDisco(retrato) }
    }

    /** Apaga o rascunho (depois de gerar a planilha, ou por Ajustes). */
    fun limpar() {
        synchronized(lock) {
            cache = emptyList()
            loja = ""
            criadoEm = 0L
        }
        escritor.execute {
            prefs.edit().remove("itens").remove("loja").remove("criadoEm").apply()
        }
    }

    fun recarregar() {
        cache = null
        loja = ""
        criadoEm = 0L
    }

    private fun lerDoDisco(): List<ItemRuptura> {
        return try {
            loja = prefs.getString("loja", "") ?: ""
            criadoEm = prefs.getLong("criadoEm", 0L)
            val arr = JSONArray(prefs.getString("itens", "[]") ?: "[]")
            val lista = ArrayList<ItemRuptura>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                lista.add(
                    ItemRuptura(
                        id = o.optString("id"),
                        codigo = o.optString("c").ifEmpty { null },
                        descricao = o.optString("d"),
                        comprador = o.optString("b"),
                        ean = o.optString("e"),
                        status = o.optString("s").ifEmpty { null },
                        manual = o.optBoolean("m"),
                        // Rascunho antigo (antes da v1.0.6) não tem "q":
                        // optString devolve "" e o estoque fica null.
                        estoque = o.optString("q").ifEmpty { null },
                        // Idem para o valor real (antes da v1.0.7): sem
                        // "r", carrega null.
                        estoqueReal = o.optString("r").ifEmpty { null },
                        adicionadoEm = o.optLong("t")
                    )
                )
            }
            lista
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun salvarNoDisco(lista: List<ItemRuptura>) {
        try {
            val arr = JSONArray()
            lista.forEach { it ->
                arr.put(JSONObject().apply {
                    put("id", it.id)
                    put("c", it.codigo ?: "")
                    put("d", it.descricao)
                    put("b", it.comprador)
                    put("e", it.ean)
                    put("s", it.status ?: "")
                    put("m", it.manual)
                    put("q", it.estoque ?: "")
                    put("r", it.estoqueReal ?: "")
                    put("t", it.adicionadoEm)
                })
            }
            prefs.edit()
                .putString("itens", arr.toString())
                .putString("loja", loja)
                .putLong("criadoEm", criadoEm)
                .apply()
        } catch (_: Exception) {
        }
    }
}
