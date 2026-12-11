package com.redemarket.ruptura

import android.content.Context
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/** Gera a planilha de ruptura no modelo oficial (.ods, D1/D2).
 *
 *  Parte do template embutido (assets/modelo_ruptura.ods), que é o
 *  arquivo original sem a aba Planilha1 e sem as linhas de dados, e
 *  preenche tudo com VALORES — sem fórmulas PROCV e sem aba oculta:
 *  o arquivo abre em qualquer programa e nunca dá erro de busca.
 *
 *  Formatação preservada do modelo: faixa azul do cabeçalho (#0084d1),
 *  faixa laranja do título (#ff950e), cabeçalho cinza da tabela
 *  (#808080), logo da rede e as validações (loja e status).
 *
 *  Nome do arquivo: RUPTURA_<LOJA>_<AAAA-MM-DD>.ods. */
object GeradorPlanilha {

    private const val NS_TABLE = "urn:oasis:names:tc:opendocument:xmlns:table:1.0"
    private const val NS_OFFICE = "urn:oasis:names:tc:opendocument:xmlns:office:1.0"
    private const val NS_TEXT = "urn:oasis:names:tc:opendocument:xmlns:text:1.0"

    fun gerar(
        context: Context,
        loja: String,
        dataRonda: Long,
        dataGeracao: Long,
        itens: List<ItemRuptura>
    ): File {
        val entradas = lerTemplate(context)
        val doc = parseXml(entradas.getValue("content.xml"))
        preencher(doc, loja, dataRonda, dataGeracao, itens)
        val contentNovo = serializar(doc)

        val dir = File(context.filesDir, "ruptura").apply { mkdirs() }
        val base = "RUPTURA_${loja}_${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(dataGeracao))}"
        var arquivo = File(dir, "$base.ods")
        var n = 2
        while (arquivo.exists()) {
            arquivo = File(dir, "${base}_$n.ods")
            n++
        }
        escreverZip(entradas, contentNovo, arquivo)
        return arquivo
    }

    /** Lê o template do assets preservando a ordem das entradas. */
    private fun lerTemplate(context: Context): LinkedHashMap<String, ByteArray> {
        val mapa = LinkedHashMap<String, ByteArray>()
        context.assets.open("modelo_ruptura.ods").use { input ->
            ZipInputStream(input).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        mapa[entry.name] = zip.readBytes()
                    }
                    entry = zip.nextEntry
                }
            }
        }
        require(mapa.containsKey("content.xml")) { "template sem content.xml" }
        require(mapa.containsKey("mimetype")) { "template sem mimetype" }
        return mapa
    }

    private fun parseXml(bytes: ByteArray): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isCoalescing = true
        }
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    }

    private fun preencher(
        doc: Document,
        loja: String,
        dataRonda: Long,
        dataGeracao: Long,
        itens: List<ItemRuptura>
    ) {
        val tabelas = doc.getElementsByTagNameNS(NS_TABLE, "table")
        var ruptura: Element? = null
        for (i in 0 until tabelas.length) {
            val el = tabelas.item(i) as Element
            if (el.getAttribute("table:name") == "RUPTURA") ruptura = el
        }
        requireNotNull(ruptura) { "template sem aba RUPTURA" }

        val linhas = linhasDaTabela(ruptura)
        require(linhas.size == 4) { "template com ${linhas.size} linhas no cabeçalho (esperava 4)" }

        val fDataExtenso = SimpleDateFormat("dd MMMM yyyy  HH:mm", Locale("pt", "BR"))
        val fDataCurta = SimpleDateFormat("dd/MM/yy HH:mm", Locale("pt", "BR"))
        val fDataIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
        val fDia = SimpleDateFormat("dd/MM/yy", Locale("pt", "BR"))

        // Linha 1: loja no canto superior direito (célula E, índice 2:
        // A1 ocupa 4 colunas e a covered-cell seguinte é 1 elemento com
        // repeated=3 — NÃO há 5 células na linha).
        setTexto(celula(linhas[0], 2), loja)
        // Linha 2: data/hora por extenso (A) e valor de data (E). As
        // fórmulas do modelo (=NOW() e =UPPER(TEXT(...))) são trocadas
        // pelos valores — D2: valores, não fórmulas.
        val celA2 = celula(linhas[1], 0)
        celA2.removeAttribute("table:formula")
        celA2.setAttribute("office:value-type", "string")
        setTexto(celA2, fDataExtenso.format(Date(dataGeracao)).uppercase(Locale("pt", "BR")))
        val celE2 = celula(linhas[1], 2)
        celE2.removeAttribute("table:formula")
        celE2.setAttribute("office:value-type", "date")
        celE2.setAttribute("office:date-value", fDataIso.format(Date(dataGeracao)))
        setTexto(celE2, fDataCurta.format(Date(dataGeracao)))
        // Linha 3: título com a data da ronda.
        setTexto(celula(linhas[2], 0), "RUPTURA de LOJA " + fDia.format(Date(dataRonda)))

        // Linhas de dados: NR° sequencial, comprador, código interno,
        // descrição e status — todos valores, na ordem da lista.
        itens.forEachIndexed { idx, item ->
            val linha = doc.createElementNS(NS_TABLE, "table:table-row")
            linha.setAttribute("table:style-name", "ro5")
            linha.appendChild(celulaNumero(doc, "ce11", idx + 1))
            linha.appendChild(celulaTexto(doc, "ce15", item.comprador))
            linha.appendChild(celulaTexto(doc, "ce16", item.codigo ?: ""))
            linha.appendChild(celulaTexto(doc, "ce22", item.descricao))
            linha.appendChild(celulaTexto(doc, "ce33", item.status ?: "", "val2"))
            val resto = doc.createElementNS(NS_TABLE, "table:table-cell")
            resto.setAttribute("table:number-columns-repeated", "1019")
            linha.appendChild(resto)
            ruptura.appendChild(linha)
        }
    }

    /** Filhos-elemento que são linhas da tabela, na ordem. */
    private fun linhasDaTabela(tabela: Element): List<Element> {
        val lista = ArrayList<Element>()
        val filhos = tabela.childNodes
        for (i in 0 until filhos.length) {
            val n = filhos.item(i)
            if (n is Element && n.localName == "table-row" && n.namespaceURI == NS_TABLE) {
                lista.add(n)
            }
        }
        return lista
    }

    /** Célula nº `indice` entre os filhos-elemento da linha (conta
     *  covered-table-cell como célula, como no arquivo original). */
    private fun celula(linha: Element, indice: Int): Element {
        var n = 0
        val filhos = linha.childNodes
        for (i in 0 until filhos.length) {
            val el = filhos.item(i)
            if (el is Element) {
                if (n == indice) return el
                n++
            }
        }
        throw IllegalStateException("linha sem célula $indice")
    }

    /** Troca o conteúdo da célula por um único parágrafo com o texto. */
    private fun setTexto(celula: Element, texto: String) {
        while (celula.hasChildNodes()) celula.removeChild(celula.firstChild)
        val doc = celula.ownerDocument
        val p = doc.createElementNS(NS_TEXT, "text:p")
        p.appendChild(doc.createTextNode(texto))
        celula.appendChild(p)
    }

    private fun celulaTexto(doc: Document, estilo: String, texto: String, validacao: String? = null): Element {
        val cel = doc.createElementNS(NS_TABLE, "table:table-cell")
        cel.setAttribute("table:style-name", estilo)
        cel.setAttribute("office:value-type", "string")
        cel.setAttribute("calcext:value-type", "string")
        if (validacao != null) cel.setAttribute("table:content-validation-name", validacao)
        setTexto(cel, texto)
        return cel
    }

    private fun celulaNumero(doc: Document, estilo: String, valor: Int): Element {
        val cel = doc.createElementNS(NS_TABLE, "table:table-cell")
        cel.setAttribute("table:style-name", estilo)
        cel.setAttribute("office:value-type", "float")
        cel.setAttribute("office:value", valor.toString())
        setTexto(cel, valor.toString())
        return cel
    }

    private fun serializar(doc: Document): ByteArray {
        val out = ByteArrayOutputStream()
        val transformer = TransformerFactory.newInstance().newTransformer()
        transformer.setOutputProperty(javax.xml.transform.OutputKeys.ENCODING, "UTF-8")
        transformer.setOutputProperty(javax.xml.transform.OutputKeys.INDENT, "no")
        transformer.transform(DOMSource(doc), StreamResult(out))
        return out.toByteArray()
    }

    /** Reescreve o .ods: mimetype primeiro, sem compressão (exigência
     *  do formato ODF); o resto comprimido, na ordem original. */
    private fun escreverZip(
        entradas: LinkedHashMap<String, ByteArray>,
        contentNovo: ByteArray,
        destino: File
    ) {
        FileOutputStream(destino).use { fos ->
            ZipOutputStream(fos).use { zip ->
                val mime = entradas.getValue("mimetype")
                val crc32 = CRC32().apply { update(mime) }
                val eMime = ZipEntry("mimetype").apply {
                    method = ZipEntry.STORED
                    size = mime.size.toLong()
                    crc = crc32.value
                }
                zip.putNextEntry(eMime)
                zip.write(mime)
                zip.closeEntry()
                for ((nome, bytes) in entradas) {
                    if (nome == "mimetype") continue
                    zip.putNextEntry(ZipEntry(nome).apply { method = ZipEntry.DEFLATED })
                    zip.write(if (nome == "content.xml") contentNovo else bytes)
                    zip.closeEntry()
                }
            }
        }
    }
}
