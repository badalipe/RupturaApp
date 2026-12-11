package com.redemarket.ruptura

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** Histórico das rupturas geradas (RF14): metadados no SharedPreferences,
 *  arquivos .xlsx em files/ruptura/. Permite reenviar sem refazer a ronda. */
class HistoricoRupturasStore(context: Context) {
    private val ctx = context.applicationContext
    private val prefs = ctx.getSharedPreferences("historico_rupturas", Context.MODE_PRIVATE)
    private val escritor = Executors.newSingleThreadExecutor()
    private val lock = Any()

    @Volatile
    private var cache: List<RupturaGerada>? = null

    fun todos(): List<RupturaGerada> {
        cache?.let { return it }
        synchronized(lock) {
            cache?.let { return it }
            val lista = lerDoDisco()
            cache = lista
            return lista
        }
    }

    fun registrar(r: RupturaGerada) {
        val retrato: List<RupturaGerada>
        synchronized(lock) {
            val atual = (todos() + r).sortedByDescending { it.data }
            cache = atual
            retrato = atual
        }
        escritor.execute { salvarNoDisco(retrato) }
    }

    /** Remove o registro e o arquivo .xlsx correspondente. */
    fun remover(id: String) {
        val alvo: RupturaGerada?
        synchronized(lock) {
            alvo = todos().find { it.id == id }
            val atual = todos().filter { it.id != id }
            cache = atual
            escritor.execute { salvarNoDisco(atual) }
        }
        alvo?.let { File(ctx.filesDir, "ruptura/${it.arquivo}").delete() }
    }

    /** Apaga todo o histórico e todos os arquivos gerados. */
    fun limpar() {
        synchronized(lock) { cache = emptyList() }
        escritor.execute {
            prefs.edit().remove("registros").apply()
            File(ctx.filesDir, "ruptura").listFiles()?.forEach { it.delete() }
        }
    }

    fun recarregar() {
        cache = null
    }

    private fun lerDoDisco(): List<RupturaGerada> {
        return try {
            val arr = JSONArray(prefs.getString("registros", "[]") ?: "[]")
            val lista = ArrayList<RupturaGerada>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                lista.add(
                    RupturaGerada(
                        id = o.optString("id"),
                        arquivo = o.optString("a"),
                        loja = o.optString("l"),
                        data = o.optLong("t"),
                        itens = o.optInt("n")
                    )
                )
            }
            lista
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun salvarNoDisco(lista: List<RupturaGerada>) {
        try {
            val arr = JSONArray()
            lista.forEach { r ->
                arr.put(JSONObject().apply {
                    put("id", r.id)
                    put("a", r.arquivo)
                    put("l", r.loja)
                    put("t", r.data)
                    put("n", r.itens)
                })
            }
            prefs.edit().putString("registros", arr.toString()).apply()
        } catch (_: Exception) {
        }
    }
}
