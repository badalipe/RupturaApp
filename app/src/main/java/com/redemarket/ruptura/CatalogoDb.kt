package com.redemarket.ruptura

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.FileOutputStream

/** Catálogo local de produtos (SQLite, gerado da aba Planilha1).
 *
 *  O banco pronto (catalogo.db) vai embutido em assets e é copiado para
 *  o armazenamento interno na primeira abertura. A importação de um
 *  catálogo novo (RF15) substitui o arquivo pelo banco gerado do .ods
 *  novo — o código de busca não muda.
 *
 *  Esquema (gerado por docs/analise/gerar_assets.py):
 *    produtos(codigo TEXT PK, comprador, descricao, ean, busca, estoque)
 *    catalogo_info(chave TEXT PK, valor) — versao_data, origem, total,
 *      com_estoque (quantos produtos vieram com quantidade)
 *
 *  A coluna `estoque` (v1.0.6) guarda a quantidade no sistema vinda da
 *  coluna ESTOQUE da planilha semanal; é null quando a planilha não tem
 *  a coluna ou o produto veio sem quantidade. Bancos antigos (asset
 *  embutido e importações anteriores) ganham a coluna na abertura, via
 *  migração — o asset não precisa ser regerado.
 *
 *  A coluna `busca` é a descrição normalizada (Busca.normalizar): a
 *  busca por nome vira LIKE por token sobre ela, sem acento, sem "***"
 *  e sem depender da ordem das palavras. */
class CatalogoDb private constructor(private val db: SQLiteDatabase) {

    data class Produto(
        val codigo: String,
        val comprador: String,
        val descricao: String,
        val ean: String,
        val estoque: String? = null
    )

    fun fechar() {
        runCatching { db.close() }
    }

    fun total(): Int = runCatching {
        db.rawQuery("SELECT COUNT(*) FROM produtos", null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
    }.getOrDefault(0)

    /** Metadados do catálogo em uso (D7): data da versão, origem, total. */
    fun metaInfo(): Map<String, String> = runCatching {
        val mapa = LinkedHashMap<String, String>()
        db.rawQuery("SELECT chave, valor FROM catalogo_info", null).use { c ->
            while (c.moveToNext()) mapa[c.getString(0)] = c.getString(1)
        }
        mapa
    }.getOrDefault(emptyMap())

    /** Busca por código exato (interno primeiro, depois EAN). */
    fun porCodigo(codigo: String): Produto? {
        val limpo = codigo.trim()
        if (limpo.isEmpty()) return null
        porCodigoExato(limpo)?.let { return it }
        return porEanExato(limpo)
    }

    fun porCodigoExato(codigo: String): Produto? =
        consultar("SELECT codigo, comprador, descricao, ean, estoque FROM produtos WHERE codigo = ? LIMIT 1", arrayOf(codigo)).firstOrNull()

    fun porEanExato(ean: String): Produto? =
        consultar("SELECT codigo, comprador, descricao, ean, estoque FROM produtos WHERE ean = ? AND ean <> '' LIMIT 1", arrayOf(ean)).firstOrNull()

    /** Busca por nome com autocompletar (RF02): todos os tokens precisam
     *  aparecer na descrição normalizada, em qualquer ordem. LIKE por
     *  substring já tolera abreviação ("adoc" acha "ADOCANTE") e plural
     *  ("tomate" acha "TOMATES"). Ordem: descrição que começa pelo
     *  primeiro token, depois a mais curta, depois o código. */
    fun buscarPorNome(termo: String, limite: Int = 25): List<Produto> {
        val toks = Busca.tokens(termo)
        if (toks.isEmpty()) return emptyList()
        val sel = toks.joinToString(" AND ") { "busca LIKE ?" }
        val args = toks.map { "%$it%" }.toTypedArray()
        val ordem = "CASE WHEN busca LIKE ? THEN 0 ELSE 1 END, LENGTH(busca), codigo"
        val argsOrdem = args + "%${toks[0]}%"
        return consultar(
            "SELECT codigo, comprador, descricao, ean, estoque FROM produtos WHERE $sel ORDER BY $ordem LIMIT $limite",
            argsOrdem
        )
    }

    /** Busca por código digitado (RF03): exato primeiro; sem exato,
     *  prefixo no código interno e depois no EAN. */
    fun buscarPorCodigoDigitado(termo: String, limite: Int = 25): List<Produto> {
        val limpo = termo.trim()
        if (limpo.isEmpty()) return emptyList()
        porCodigoExato(limpo)?.let { return listOf(it) }
        porEanExato(limpo)?.let { return listOf(it) }
        return consultar(
            "SELECT codigo, comprador, descricao, ean, estoque FROM produtos " +
                "WHERE codigo LIKE ? OR ean LIKE ? ORDER BY codigo LIMIT $limite",
            arrayOf("$limpo%", "$limpo%")
        )
    }

    private fun consultar(sql: String, args: Array<String>): List<Produto> = runCatching {
        val lista = ArrayList<Produto>()
        db.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                lista.add(
                    Produto(
                        codigo = c.getString(0),
                        comprador = c.getString(1),
                        descricao = c.getString(2).trim(),
                        ean = c.getString(3) ?: "",
                        estoque = c.getString(4)?.trim()?.ifEmpty { null }
                    )
                )
            }
        }
        lista
    }.getOrDefault(emptyList())

    companion object {
        private const val NOME_BANCO = "catalogo.db"
        private const val ASSET_BANCO = "catalogo.db"

        @Volatile
        private var instancia: CatalogoDb? = null

        /** Abre o catálogo (copia o banco embutido na primeira vez). */
        fun abrir(context: Context): CatalogoDb {
            instancia?.let { return it }
            synchronized(this) {
                instancia?.let { return it }
                val arquivo = File(context.filesDir, NOME_BANCO)
                if (!arquivo.exists()) {
                    context.assets.open(ASSET_BANCO).use { input ->
                        FileOutputStream(arquivo).use { output ->
                            input.copyTo(output)
                        }
                    }
                }
                val db = SQLiteDatabase.openDatabase(
                    arquivo.path, null, SQLiteDatabase.OPEN_READWRITE
                )
                migrar(db)
                return CatalogoDb(db).also { instancia = it }
            }
        }

        /** Migração v1.0.6: bancos antigos (asset embutido e catálogos
         *  importados antes da coluna ESTOQUE existir) ganham a coluna
         *  `estoque` vazia na primeira abertura. */
        private fun migrar(db: SQLiteDatabase) {
            runCatching {
                val colunas = HashSet<String>()
                db.rawQuery("PRAGMA table_info(produtos)", null).use { c ->
                    val idx = c.getColumnIndex("name")
                    while (c.moveToNext()) colunas.add(c.getString(idx))
                }
                if (colunas.isNotEmpty() && "estoque" !in colunas) {
                    db.execSQL("ALTER TABLE produtos ADD COLUMN estoque TEXT")
                }
            }
        }

        /** Substitui o banco em uso pelo gerado na importação (RF15) e
         *  reabre. Devolve false se o arquivo novo não for um catálogo
         *  válido. */
        fun substituir(context: Context, novoBanco: File): Boolean {
            synchronized(this) {
                return try {
                    val teste = SQLiteDatabase.openDatabase(
                        novoBanco.path, null, SQLiteDatabase.OPEN_READONLY
                    )
                    val ok = teste.rawQuery(
                        "SELECT COUNT(*) FROM produtos", null
                    ).use { it.moveToFirst() && it.getInt(0) > 0 }
                    teste.close()
                    if (!ok) return false
                    instancia?.fechar()
                    instancia = null
                    val destino = File(context.filesDir, NOME_BANCO)
                    novoBanco.copyTo(destino, overwrite = true)
                    abrir(context)
                    true
                } catch (_: Exception) {
                    instancia = null
                    false
                }
            }
        }

        fun esquecerInstancia() {
            instancia?.fechar()
            instancia = null
        }
    }
}
