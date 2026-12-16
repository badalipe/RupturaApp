package com.redemarket.ruptura

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.text.Normalizer
import java.util.zip.ZipInputStream

/** Importa um catálogo novo a partir do .ods que a direção enviar
 *  (RF15 / D7): lê a aba Planilha1 do arquivo, gera um banco novo e
 *  substitui o catálogo em uso. Roda fora da thread de interface.
 *
 *  A data da versão vem do dc:date do meta.xml do arquivo; sem ela,
 *  usa a data de modificação do arquivo. */
object ImportadorCatalogo {

    data class Resultado(
        val total: Int,
        val versaoData: String,
        val origem: String,
        val comEstoque: Int
    )

    fun importar(context: Context, uri: Uri): Result<Resultado> {
        return try {
            val origem = nomeArquivo(context, uri)
            var metaXml: String? = null
            var contentBytes: ByteArray? = null
            context.contentResolver.openInputStream(uri)?.use { input ->
                ZipInputStream(input).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        when (entry.name) {
                            "content.xml" -> contentBytes = zip.readBytes()
                            "meta.xml" -> metaXml = zip.readBytes().decodeToString()
                        }
                        entry = zip.nextEntry
                    }
                }
            }
            val bytes = contentBytes ?: return Result.failure(
                IllegalStateException("Arquivo inválido: sem content.xml")
            )
            val versaoData = dataVersao(metaXml) ?: dataArquivo(context, uri)
            val produtos = lerPlanilha1(bytes)
            if (produtos.isEmpty()) {
                return Result.failure(
                    IllegalStateException("Não encontrei produtos na aba Planilha1 do arquivo")
                )
            }
            val temp = File(context.cacheDir, "catalogo_novo.db").apply { delete() }
            val db = SQLiteDatabase.openOrCreateDatabase(temp, null)
            try {
                db.beginTransaction()
                db.execSQL(
                    "CREATE TABLE produtos (codigo TEXT PRIMARY KEY, comprador TEXT NOT NULL," +
                        " descricao TEXT NOT NULL, ean TEXT NOT NULL DEFAULT ''," +
                        " busca TEXT NOT NULL, estoque TEXT)"
                )
                db.execSQL("CREATE INDEX idx_produtos_busca ON produtos(busca)")
                db.execSQL("CREATE INDEX idx_produtos_ean ON produtos(ean)")
                db.execSQL("CREATE TABLE catalogo_info (chave TEXT PRIMARY KEY, valor TEXT NOT NULL)")
                val stmt = db.compileStatement(
                    "INSERT INTO produtos VALUES (?,?,?,?,?,?)"
                )
                produtos.forEach { produto ->
                    stmt.bindString(1, produto.codigo)
                    stmt.bindString(2, produto.comprador)
                    stmt.bindString(3, produto.descricao)
                    stmt.bindString(4, produto.ean)
                    stmt.bindString(5, normalizar(produto.descricao))
                    if (produto.estoque != null) {
                        stmt.bindString(6, produto.estoque)
                    } else {
                        stmt.bindNull(6)
                    }
                    stmt.executeInsert()
                    stmt.clearBindings()
                }
                val info = db.compileStatement(
                    "INSERT INTO catalogo_info VALUES (?,?)"
                )
                val comEstoque = produtos.count { it.estoque != null }
                val metadados = mutableListOf(
                    "versao_data" to versaoData,
                    "origem" to origem,
                    "total" to produtos.size.toString(),
                    "com_estoque" to comEstoque.toString()
                )
                // Fonte direta (v1.0.10): a importação manual marca a
                // data do estoque para a lista automática mais velha
                // não sobrescrever. Sem coluna de estoque, nenhuma
                // marca — a fonte direta pode preencher depois.
                if (comEstoque > 0) {
                    metadados += "estoque_atualizado_em" to versaoData
                    metadados += "estoque_origem" to "manual"
                }
                metadados.forEach { (k, v) ->
                    info.bindString(1, k)
                    info.bindString(2, v)
                    info.executeInsert()
                    info.clearBindings()
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
                db.close()
            }
            if (!CatalogoDb.substituir(context, temp)) {
                temp.delete()
                return Result.failure(
                    IllegalStateException("O arquivo novo não passou na verificação do catálogo")
                )
            }
            temp.delete()
            Result.success(
                Resultado(
                    total = produtos.size,
                    versaoData = versaoData,
                    origem = origem,
                    comEstoque = produtos.count { it.estoque != null }
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Lê a aba Planilha1 por streaming (XmlPullParser): o content.xml
     *  tem ~10 MB e o DOM inteiro pesaria demais na memória do aparelho.
     *
     *  Colunas posicionais: 0=código interno, 1=comprador, 2=descrição,
     *  3=EAN. A quantidade em estoque (v1.0.6) vem de uma coluna extra
     *  detectada por [detectarColunaEstoque] — a planilha atual não tem
     *  essa coluna e importa igual, com estoque null para todos. */
    private fun lerPlanilha1(bytes: ByteArray): List<ProdutoBruto> {
        val linhas = ArrayList<List<String>>()
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setInput(bytes.inputStream(), "UTF-8")
        }
        var tabelaAtual: String? = null
        var emLinha = false
        var emCelula = false
        var celulas = mutableListOf<String>()
        var textoCelula = StringBuilder()
        var repetirCelula = 1
        var evento = parser.eventType
        while (evento != XmlPullParser.END_DOCUMENT) {
            when (evento) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "table" -> tabelaAtual = parser.getAttributeValue(
                        "urn:oasis:names:tc:opendocument:xmlns:table:1.0", "name"
                    )
                    "table-row" -> if (tabelaAtual == "Planilha1") {
                        emLinha = true
                        celulas = mutableListOf()
                    }
                    "table-cell" -> if (emLinha) {
                        emCelula = true
                        textoCelula = StringBuilder()
                        repetirCelula = parser.getAttributeValue(
                            "urn:oasis:names:tc:opendocument:xmlns:table:1.0",
                            "number-columns-repeated"
                        )?.toIntOrNull() ?: 1
                    }
                    "p" -> if (emCelula) {
                        textoCelula.append(parser.nextText())
                    }
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "table-cell" -> if (emLinha && emCelula) {
                        val texto = textoCelula.toString()
                        repeat(repetirCelula.coerceAtMost(10)) { celulas.add(texto) }
                        emCelula = false
                    }
                    "table-row" -> if (emLinha) {
                        linhas.add(celulas)
                        emLinha = false
                    }
                    "table" -> if (tabelaAtual == "Planilha1") break
                }
            }
            evento = parser.next()
        }

        val deteccao = detectarColunaEstoque(linhas)
        val produtos = ArrayList<ProdutoBruto>()
        linhas.forEachIndexed { indice, linha ->
            if (indice == deteccao.linhaCabecalho) return@forEachIndexed
            val codigo = linha.getOrNull(0)?.trim().orEmpty()
            if (codigo.isEmpty()) return@forEachIndexed
            produtos.add(
                ProdutoBruto(
                    codigo = codigo,
                    comprador = linha.getOrNull(1)?.trim().orEmpty(),
                    descricao = linha.getOrNull(2)?.trim().orEmpty(),
                    ean = linha.getOrNull(3)?.trim().orEmpty(),
                    estoque = deteccao.coluna?.let { estoqueValido(linha.getOrNull(it)) }
                )
            )
        }
        return produtos
    }

    private data class DeteccaoEstoque(val coluna: Int?, val linhaCabecalho: Int)

    /** Acha a coluna da quantidade em estoque na Planilha1:
     *  1. cabeçalho — alguma célula das primeiras linhas, a partir da
     *     5ª coluna, casando com ESTOQUE/SALDO/QTD/QUANTIDADE (a linha
     *     do cabeçalho é pulada na leitura dos produtos);
     *  2. sem cabeçalho, a 5ª coluna (índice 4) quando os valores dela
     *     forem numéricos na grande maioria das linhas de produto.
     *  Sem nenhum dos dois, devolve coluna null (planilha sem estoque). */
    private fun detectarColunaEstoque(linhas: List<List<String>>): DeteccaoEstoque {
        val cabecalho = Regex("estoq|saldo|qtd|quant", RegexOption.IGNORE_CASE)
        for ((indiceLinha, linha) in linhas.take(5).withIndex()) {
            for (coluna in 4 until linha.size) {
                if (cabecalho.containsMatchIn(semAcentos(linha[coluna]))) {
                    return DeteccaoEstoque(coluna, indiceLinha)
                }
            }
        }
        var preenchidos = 0
        var numericos = 0
        for (linha in linhas) {
            if (linha.getOrNull(0)?.trim().isNullOrEmpty()) continue
            val valor = linha.getOrNull(4)?.trim().orEmpty()
            if (valor.isEmpty()) continue
            preenchidos++
            if (estoqueValido(valor) != null) numericos++
        }
        val coluna = if (preenchidos > 0 && numericos * 5 >= preenchidos * 4) 4 else null
        return DeteccaoEstoque(coluna, -1)
    }

    /** Valida e normaliza uma quantidade da planilha: aceita "12",
     *  "12,5", "12.5", "1.234" (milhar pt-BR), negativos; vazio ou
     *  texto devolve null. Guarda a forma canônica com ponto decimal
     *  e sem zeros à toa ("12.5", "-3", "1234"). */
    private fun estoqueValido(texto: String?): String? {
        val limpo = texto?.trim().orEmpty()
        if (limpo.isEmpty()) return null
        val padrao = Regex("""^[+-]?(\d{1,3}(\.\d{3})+(,\d+)?|\d+([.,]\d+)?)$""")
        if (!padrao.matches(limpo)) return null
        val negativo = limpo.startsWith("-")
        val semSinal = limpo.trimStart('+', '-')
        val canonico = if (Regex("""^\d{1,3}(\.\d{3})+(,\d+)?$""").matches(semSinal)) {
            semSinal.replace(".", "").replace(',', '.')
        } else {
            semSinal.replace(',', '.')
        }
        val partes = canonico.split(".")
        val inteiro = partes[0].trimStart('0').ifEmpty { "0" }
        val fracao = partes.getOrNull(1)?.trimEnd('0').orEmpty()
        if (inteiro == "0" && fracao.isEmpty()) return "0"
        val sinal = if (negativo) "-" else ""
        return if (fracao.isEmpty()) "$sinal$inteiro" else "$sinal$inteiro.$fracao"
    }

    private fun semAcentos(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")

    private data class ProdutoBruto(
        val codigo: String,
        val comprador: String,
        val descricao: String,
        val ean: String,
        val estoque: String?
    )

    /** Mesma normalização de Busca.normalizar (duplicada aqui para o
     *  importador não depender da Activity). */
    private fun normalizar(s: String): String {
        val semAcento = Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
        return semAcento.uppercase()
            .replace('*', ' ')
            .replace(Regex("[^A-Z0-9 ]+"), " ")
            .replace(Regex(" +"), " ")
            .trim()
    }

    private fun dataVersao(metaXml: String?): String? {
        if (metaXml == null) return null
        return Regex("<dc:date>(\\d{4}-\\d{2}-\\d{2})")
            .find(metaXml)?.groupValues?.getOrNull(1)
    }

    private fun dataArquivo(context: Context, uri: Uri): String {
        val last = try {
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    if (idx >= 0) c.getLong(idx) else 0L
                } else 0L
            } ?: 0L
        } catch (_: Exception) {
            0L
        }
        val data = if (last > 0) last else System.currentTimeMillis()
        return java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .format(java.util.Date(data))
    }

    private fun nomeArquivo(context: Context, uri: Uri): String {
        return try {
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) c.getString(idx) else null
                } else null
            } ?: uri.lastPathSegment ?: "catalogo.ods"
        } catch (_: Exception) {
            uri.lastPathSegment ?: "catalogo.ods"
        }
    }
}
