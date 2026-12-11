package com.redemarket.ruptura

import java.text.Normalizer

/** Normalização da busca — espelho exato do script Python que gerou o
 *  catálogo (docs/analise/gerar_assets.py) e dos testes de aceitação:
 *  maiúsculas, sem acento, "***" vira espaço, resto vira espaço,
 *  espaços colapsados. É isso que faz "adocante linea" achar
 *  "ADOCANTE LINEA PO C/100 ENV 0,8G" e "torta richs" achar a torta
 *  cadastrada com "***" no começo. */
object Busca {
    fun normalizar(s: String): String {
        val semAcento = Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
        return semAcento.uppercase()
            .replace('*', ' ')
            .replace(Regex("[^A-Z0-9 ]+"), " ")
            .replace(Regex(" +"), " ")
            .trim()
    }

    fun tokens(termo: String): List<String> =
        normalizar(termo).split(' ').filter { it.isNotEmpty() }

    /** Só números = código (interno ou de barras), nunca nome. */
    fun ehCodigo(termo: String): Boolean {
        val limpo = termo.trim()
        return limpo.isNotEmpty() && limpo.all { it.isDigit() }
    }
}
