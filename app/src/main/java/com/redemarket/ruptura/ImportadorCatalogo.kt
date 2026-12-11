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

    data class Resultado(val total: Int, val versaoData: String, val origem: String)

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
                        " descricao TEXT NOT NULL, ean TEXT NOT NULL DEFAULT '', busca TEXT NOT NULL)"
                )
                db.execSQL("CREATE INDEX idx_produtos_busca ON produtos(busca)")
                db.execSQL("CREATE INDEX idx_produtos_ean ON produtos(ean)")
                db.execSQL("CREATE TABLE catalogo_info (chave TEXT PRIMARY KEY, valor TEXT NOT NULL)")
                val stmt = db.compileStatement(
                    "INSERT INTO produtos VALUES (?,?,?,?,?)"
                )
                produtos.forEach { (codigo, comprador, descricao, ean) ->
                    stmt.bindString(1, codigo)
                    stmt.bindString(2, comprador)
                    stmt.bindString(3, descricao)
                    stmt.bindString(4, ean)
                    stmt.bindString(5, normalizar(descricao))
                    stmt.executeInsert()
                    stmt.clearBindings()
                }
                val info = db.compileStatement(
                    "INSERT INTO catalogo_info VALUES (?,?)"
                )
                listOf(
                    "versao_data" to versaoData,
                    "origem" to origem,
                    "total" to produtos.size.toString()
                ).forEach { (k, v) ->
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
            Result.success(Resultado(produtos.size, versaoData, origem))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Lê a aba Planilha1 por streaming (XmlPullParser): o content.xml
     *  tem ~10 MB e o DOM inteiro pesaria demais na memória do aparelho. */
    private fun lerPlanilha1(bytes: ByteArray): List<ProdutoBruto> {
        val produtos = ArrayList<ProdutoBruto>()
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
                        val codigo = celulas.getOrNull(0)?.trim().orEmpty()
                        if (codigo.isNotEmpty()) {
                            produtos.add(
                                ProdutoBruto(
                                    codigo = codigo,
                                    comprador = celulas.getOrNull(1)?.trim().orEmpty(),
                                    descricao = celulas.getOrNull(2)?.trim().orEmpty(),
                                    ean = celulas.getOrNull(3)?.trim().orEmpty()
                                )
                            )
                        }
                        emLinha = false
                    }
                    "table" -> if (tabelaAtual == "Planilha1") break
                }
            }
            evento = parser.next()
        }
        return produtos
    }

    private data class ProdutoBruto(
        val codigo: String,
        val comprador: String,
        val descricao: String,
        val ean: String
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
