package com.redemarket.ruptura

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Gera a planilha de ruptura em .xlsx (v1.0.3, D1 alterada: o arquivo
 *  GERADO sai em Excel; a importação de catálogo continua em .ods).
 *
 *  O pacote xlsx é montado à mão, sem dependência nova (nada de Apache
 *  POI): um zip com [Content_Types].xml, _rels/.rels, xl/workbook.xml,
 *  xl/styles.xml, xl/worksheets/sheet1.xml e o desenho com o logo da
 *  rede (PNG extraído do template embutido em assets/modelo_ruptura.ods).
 *
 *  Visual reproduzido do modelo oficial: faixa azul do cabeçalho
 *  (#0084d1) com o logo e a loja, data por extenso, faixa laranja do
 *  título (#ff950e), cabeçalho cinza da tabela (#808080), colunas
 *  NR° | COMPRADOR | CÓD. INTERNO | DESCRIÇÃO DO PRODUTO | STATUS.
 *  Só valores preenchidos, sem fórmulas, sem aba oculta — o arquivo
 *  abre em qualquer programa e nunca dá erro de busca.
 *
 *  Nome do arquivo: RUPTURA_<LOJA>_<AAAA-MM-DD>.xlsx. */
object GeradorPlanilha {

    fun gerar(
        context: Context,
        loja: String,
        dataRonda: Long,
        dataGeracao: Long,
        itens: List<ItemRuptura>
    ): File {
        val logo = lerLogo(context)
        val sheetXml = montarSheetXml(loja, dataRonda, dataGeracao, itens)

        val dir = File(context.filesDir, "ruptura").apply { mkdirs() }
        val base = "RUPTURA_${loja}_${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(dataGeracao))}"
        var arquivo = File(dir, "$base.xlsx")
        var n = 2
        while (arquivo.exists()) {
            arquivo = File(dir, "${base}_$n.xlsx")
            n++
        }
        escreverXlsx(sheetXml, logo, arquivo)
        return arquivo
    }

    /** Extrai o logo da rede (PNG) do template embutido; null se não
     *  existir — nesse caso a planilha sai sem o desenho. */
    private fun lerLogo(context: Context): ByteArray? {
        return try {
            context.assets.open("modelo_ruptura.ods").use { input ->
                ZipInputStream(input).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory && entry.name.startsWith("Pictures/")
                            && entry.name.endsWith(".png", ignoreCase = true)
                        ) return zip.readBytes()
                        entry = zip.nextEntry
                    }
                    null
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Escapa texto para XML (descrições e nomes vêm do usuário). */
    private fun esc(texto: String): String {
        val sb = StringBuilder(texto.length)
        for (ch in texto) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /** Serial de data do Excel (dias desde 1899-12-30) para a célula E2. */
    private fun serialData(millis: Long): String =
        String.format(Locale.US, "%.6f", millis / 86400000.0 + 25569.0)

    private fun celulaTexto(ref: String, estilo: Int, texto: String): String =
        """<c r="$ref" s="$estilo" t="inlineStr"><is><t xml:space="preserve">${esc(texto)}</t></is></c>"""

    private fun celulaNumero(ref: String, estilo: Int, valor: Int): String =
        """<c r="$ref" s="$estilo"><v>$valor</v></c>"""

    private fun montarSheetXml(
        loja: String,
        dataRonda: Long,
        dataGeracao: Long,
        itens: List<ItemRuptura>
    ): String {
        val fDataExtenso = SimpleDateFormat("dd MMMM yyyy  HH:mm", Locale("pt", "BR"))
        val fDia = SimpleDateFormat("dd/MM/yy", Locale("pt", "BR"))

        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""")
        sb.append("""<sheetPr><tabColor rgb="FF76003B"/></sheetPr>""")
        sb.append("""<sheetViews><sheetView workbookViewId="0" showGridLines="true"><selection activeCell="A1" sqref="A1"/></sheetView></sheetViews>""")
        sb.append("""<sheetFormatPr defaultColWidth="11.53515625" defaultRowHeight="12.8"/>""")
        sb.append("""<cols><col min="1" max="1" width="4.87" customWidth="true"/><col min="2" max="2" width="12.94" customWidth="true"/><col min="3" max="3" width="9.6" customWidth="true"/><col min="4" max="4" width="35.61" customWidth="true"/><col min="5" max="5" width="23.5" customWidth="true"/></cols>""")
        sb.append("<sheetData>")

        // Linha 1: logo + "REDE MARKET" (A1:D1) e loja (E1), faixa azul.
        sb.append("""<row r="1" ht="37.3" customHeight="true">""")
        sb.append(celulaTexto("A1", 1, "REDE MARKET"))
        sb.append("""<c r="B1" s="1"/><c r="C1" s="1"/><c r="D1" s="1"/>""")
        sb.append(celulaTexto("E1", 2, loja))
        sb.append("</row>")

        // Linha 2: data/hora por extenso (A2:D2, texto) e valor de data
        // (E2, número serial com formato dd/mm/yy hh:mm) — valores, não
        // fórmulas (D2: valores, não fórmulas).
        sb.append("""<row r="2" ht="28.35" customHeight="true">""")
        sb.append(celulaTexto("A2", 3, fDataExtenso.format(Date(dataGeracao)).uppercase(Locale("pt", "BR"))))
        sb.append("""<c r="B2" s="3"/><c r="C2" s="3"/><c r="D2" s="3"/>""")
        sb.append("""<c r="E2" s="4"><v>${serialData(dataGeracao)}</v></c>""")
        sb.append("</row>")

        // Linha 3: título com a data da ronda (A3:E3), faixa laranja.
        sb.append("""<row r="3" ht="31.3" customHeight="true">""")
        sb.append(celulaTexto("A3", 5, "RUPTURA de LOJA " + fDia.format(Date(dataRonda))))
        sb.append("""<c r="B3" s="5"/><c r="C3" s="5"/><c r="D3" s="5"/><c r="E3" s="5"/>""")
        sb.append("</row>")

        // Linha 4: cabeçalho da tabela, faixa cinza.
        sb.append("<row r=\"4\">")
        sb.append(celulaTexto("A4", 6, "NR°"))
        sb.append(celulaTexto("B4", 6, "COMPRADOR"))
        sb.append(celulaTexto("C4", 6, "CÓD. INTERNO"))
        sb.append(celulaTexto("D4", 6, "DESCRIÇÃO DO PRODUTO"))
        sb.append(celulaTexto("E4", 6, "STATUS"))
        sb.append("</row>")

        // Linhas de dados: NR° sequencial, comprador, código interno,
        // descrição e status — todos valores, na ordem da lista.
        itens.forEachIndexed { idx, item ->
            val r = 5 + idx
            sb.append("""<row r="$r" ht="14.7" customHeight="true">""")
            sb.append(celulaNumero("A$r", 7, idx + 1))
            sb.append(celulaTexto("B$r", 8, item.comprador))
            sb.append(celulaTexto("C$r", 8, item.codigo ?: ""))
            sb.append(celulaTexto("D$r", 9, item.descricao))
            // STATUS com o valor real junto quando houver ("AJUSTE DE
            // ESTOQUE (real: 12)") — sem coluna nova no modelo oficial.
            sb.append(celulaTexto("E$r", 10, statusParaPlanilha(item)))
            sb.append("</row>")
        }

        sb.append("</sheetData>")
        sb.append("""<mergeCells count="3"><mergeCell ref="A1:D1"/><mergeCell ref="A2:D2"/><mergeCell ref="A3:E3"/></mergeCells>""")
        sb.append("""<pageMargins left="0.7875" right="0.7875" top="1.025" bottom="1.025" header="0.7875" footer="0.7875"/>""")
        sb.append("""<pageSetup paperSize="9" orientation="portrait" fitToWidth="1" fitToHeight="1"/>""")
        sb.append("""<drawing r:id="rId1"/>""")
        sb.append("</worksheet>")
        return sb.toString()
    }

    private fun escreverXlsx(sheetXml: String, logo: ByteArray?, destino: File) {
        val temLogo = logo != null
        // A planilha referencia o desenho só quando há logo; sem logo o
        // arquivo sai válido do mesmo jeito, só sem a imagem.
        val sheetFinal = if (temLogo) sheetXml
        else sheetXml.replace("""<drawing r:id="rId1"/>""", "")
        val sheetRels = if (temLogo) SHEET_RELS_COM_LOGO else SHEET_RELS_SEM_LOGO
        val contentTypes = if (temLogo) CONTENT_TYPES_COM_LOGO else CONTENT_TYPES_SEM_LOGO

        FileOutputStream(destino).use { fos ->
            ZipOutputStream(fos).use { zip ->
                escreverEntrada(zip, "[Content_Types].xml", contentTypes.toByteArray(Charsets.UTF_8))
                escreverEntrada(zip, "_rels/.rels", RELS_RAIZ.toByteArray(Charsets.UTF_8))
                escreverEntrada(zip, "docProps/core.xml", CORE_PROPS.toByteArray(Charsets.UTF_8))
                escreverEntrada(zip, "docProps/app.xml", APP_PROPS.toByteArray(Charsets.UTF_8))
                escreverEntrada(zip, "xl/workbook.xml", WORKBOOK.toByteArray(Charsets.UTF_8))
                escreverEntrada(zip, "xl/_rels/workbook.xml.rels", WORKBOOK_RELS.toByteArray(Charsets.UTF_8))
                escreverEntrada(zip, "xl/styles.xml", STYLES.toByteArray(Charsets.UTF_8))
                escreverEntrada(zip, "xl/worksheets/sheet1.xml", sheetFinal.toByteArray(Charsets.UTF_8))
                escreverEntrada(zip, "xl/worksheets/_rels/sheet1.xml.rels", sheetRels.toByteArray(Charsets.UTF_8))
                if (temLogo) {
                    escreverEntrada(zip, "xl/drawings/drawing1.xml", DRAWING.toByteArray(Charsets.UTF_8))
                    escreverEntrada(zip, "xl/drawings/_rels/drawing1.xml.rels", DRAWING_RELS.toByteArray(Charsets.UTF_8))
                    escreverEntrada(zip, "xl/media/image1.png", logo!!)
                }
            }
        }
    }

    private fun escreverEntrada(zip: ZipOutputStream, nome: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(nome).apply { method = ZipEntry.DEFLATED })
        zip.write(bytes)
        zip.closeEntry()
    }

    private const val RELS_RAIZ = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
        """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
        """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>""" +
        """</Relationships>"""

    private const val CORE_PROPS = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
        """<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Ruptura de Loja</dc:title><dc:creator>Redemarket</dc:creator></cp:coreProperties>"""

    private const val APP_PROPS = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
        """<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties"><Application>RupturaApp</Application></Properties>"""

    private const val WORKBOOK = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
        """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""" +
        """<sheets><sheet name="RUPTURA" sheetId="1" r:id="rId1"/></sheets></workbook>"""

    private const val WORKBOOK_RELS = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
        """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
        """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>""" +
        """<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>""" +
        """</Relationships>"""

    private const val SHEET_RELS_COM_LOGO = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
        """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
        """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/drawing" Target="../drawings/drawing1.xml"/>""" +
        """</Relationships>"""

    private const val SHEET_RELS_SEM_LOGO = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
        """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"></Relationships>"""

    private const val DRAWING_RELS = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
        """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
        """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/image1.png"/>""" +
        """</Relationships>"""

    /** Logo no mesmo lugar e tamanho do modelo: canto superior esquerdo
     *  da faixa azul (A1), 2,521 cm x 1,224 cm, com o mesmo recorte.
     *  ATENÇÃO: o XML é byte a byte igual ao que o LibreOffice gera ao
     *  converter o .ods — a primeira versão deste const tinha
     *  "</a:spPr>" no lugar de "</xdr:spPr>" (prefixo errado) e o XML
     *  ficava mal-formado: o LibreOffice abria a planilha mas ignorava
     *  o desenho em silêncio e o logo não aparecia. */
    private const val DRAWING = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
""" +
        """<xdr:wsDr xmlns:xdr="http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""" +
        """<xdr:twoCellAnchor editAs="oneCell"><xdr:from><xdr:col>0</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>0</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:from>""" +
        """<xdr:to><xdr:col>1</xdr:col><xdr:colOff>564480</xdr:colOff><xdr:row>0</xdr:row><xdr:rowOff>440640</xdr:rowOff></xdr:to>""" +
        """<xdr:pic><xdr:nvPicPr><xdr:cNvPr id="0" name="Figura 2" descr=""></xdr:cNvPr><xdr:cNvPicPr/></xdr:nvPicPr>""" +
        """<xdr:blipFill><a:blip r:embed="rId1"></a:blip><a:srcRect l="0" t="20818" r="0" b="19364"/><a:stretch/></xdr:blipFill>""" +
        """<xdr:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="907560" cy="440640"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom><a:ln w="0"><a:noFill/></a:ln></xdr:spPr></xdr:pic>""" +
        """<xdr:clientData/></xdr:twoCellAnchor></xdr:wsDr>"""

    private const val CONTENT_TYPES_COM_LOGO = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
        """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""" +
        """<Default Extension="xml" ContentType="application/xml"/><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="png" ContentType="image/png"/>""" +
        """<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>""" +
        """<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""" +
        """<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""" +
        """<Override PartName="/xl/drawings/drawing1.xml" ContentType="application/vnd.openxmlformats-officedocument.drawing+xml"/>""" +
        """<Override PartName="/xl/media/image1.png" ContentType="image/png"/>""" +
        """<Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>""" +
        """<Override PartName="/docProps/app.xml" ContentType="application/vnd.openxmlformats-officedocument.extended-properties+xml"/>""" +
        """</Types>"""

    private const val CONTENT_TYPES_SEM_LOGO = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
        """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""" +
        """<Default Extension="xml" ContentType="application/xml"/><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""" +
        """<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>""" +
        """<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""" +
        """<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""" +
        """<Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>""" +
        """<Override PartName="/docProps/app.xml" ContentType="application/vnd.openxmlformats-officedocument.extended-properties+xml"/>""" +
        """</Types>"""

    /** Estilos espelhados do modelo oficial (mesmas fontes, cores e
     *  bordas que o LibreOffice resolve ao converter o .ods):
     *  0 padrão · 1 logo (Impact 18, azul) · 2 loja (16 negrito, azul)
     *  · 3 data extenso (Arial 14 negrito) · 4 data valor (Arial 9
     *  negrito branca, dd/mm/yy hh:mm) · 5 título (Impact 14 negrito,
     *  laranja) · 6 cabeçalho (9 negrito, cinza) · 7 número · 8 texto
     *  centralizado · 9 descrição (8 negrito, à esquerda) · 10 status
     *  (8 negrito, centralizado). */
    private const val STYLES = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
        """<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""" +
        """<numFmts count="1"><numFmt numFmtId="164" formatCode="dd/mm/yy hh:mm"/></numFmts>""" +
        """<fonts count="9">""" +
        """<font><sz val="10"/><name val="Arial"/></font>""" +
        """<font><sz val="18"/><name val="Impact"/></font>""" +
        """<font><b/><sz val="16"/><name val="Amiri Quran"/></font>""" +
        """<font><b/><sz val="14"/><name val="Arial"/></font>""" +
        """<font><b/><sz val="9"/><color rgb="FFFFFE"/><name val="Arial"/></font>""" +
        """<font><b/><sz val="14"/><name val="Impact"/></font>""" +
        """<font><b/><sz val="9"/><name val="Bahnschrift SemiCondensed"/></font>""" +
        """<font><sz val="8"/><name val="Arial"/></font>""" +
        """<font><b/><sz val="8"/><name val="Arial"/></font>""" +
        """</fonts>""" +
        """<fills count="5">""" +
        """<fill><patternFill patternType="none"/></fill>""" +
        """<fill><patternFill patternType="gray125"/></fill>""" +
        """<fill><patternFill patternType="solid"><fgColor rgb="FF0084D1"/><bgColor rgb="FF0084D1"/></patternFill></fill>""" +
        """<fill><patternFill patternType="solid"><fgColor rgb="FFFF950E"/><bgColor rgb="FFFF950E"/></patternFill></fill>""" +
        """<fill><patternFill patternType="solid"><fgColor rgb="FF808080"/><bgColor rgb="FF808080"/></patternFill></fill>""" +
        """</fills>""" +
        """<borders count="2">""" +
        """<border><left/><right/><top/><bottom/><diagonal/></border>""" +
        """<border><left style="thin"/><right style="thin"/><top style="thin"/><bottom style="thin"/><diagonal/></border>""" +
        """</borders>""" +
        """<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>""" +
        """<cellXfs count="11">""" +
        """<xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>""" +
        """<xf numFmtId="0" fontId="1" fillId="2" borderId="1" xfId="0" applyFont="true" applyFill="true" applyBorder="true" applyAlignment="true"><alignment horizontal="center" vertical="center" wrapText="true"/></xf>""" +
        """<xf numFmtId="0" fontId="2" fillId="2" borderId="0" xfId="0" applyFont="true" applyFill="true" applyAlignment="true"><alignment horizontal="center" vertical="center" wrapText="true"/></xf>""" +
        """<xf numFmtId="0" fontId="3" fillId="0" borderId="0" xfId="0" applyFont="true" applyAlignment="true"><alignment horizontal="center" vertical="center" wrapText="false"/></xf>""" +
        """<xf numFmtId="164" fontId="4" fillId="0" borderId="0" xfId="0" applyNumberFormat="true" applyFont="true" applyAlignment="true"><alignment horizontal="center" vertical="center" wrapText="false"/></xf>""" +
        """<xf numFmtId="0" fontId="5" fillId="3" borderId="1" xfId="0" applyFont="true" applyFill="true" applyBorder="true" applyAlignment="true"><alignment horizontal="center" vertical="center" wrapText="true"/></xf>""" +
        """<xf numFmtId="0" fontId="6" fillId="4" borderId="1" xfId="0" applyFont="true" applyFill="true" applyBorder="true" applyAlignment="true"><alignment horizontal="center" vertical="center" wrapText="true"/></xf>""" +
        """<xf numFmtId="0" fontId="7" fillId="0" borderId="1" xfId="0" applyFont="true" applyBorder="true" applyAlignment="true"><alignment horizontal="center" vertical="center"/></xf>""" +
        """<xf numFmtId="0" fontId="7" fillId="0" borderId="1" xfId="0" applyFont="true" applyBorder="true" applyAlignment="true"><alignment horizontal="center" vertical="center"/></xf>""" +
        """<xf numFmtId="0" fontId="8" fillId="0" borderId="1" xfId="0" applyFont="true" applyBorder="true" applyAlignment="true"><alignment horizontal="left" vertical="center" wrapText="true"/></xf>""" +
        """<xf numFmtId="0" fontId="8" fillId="0" borderId="1" xfId="0" applyFont="true" applyBorder="true" applyAlignment="true"><alignment horizontal="center" vertical="center" wrapText="true"/></xf>""" +
        """</cellXfs>""" +
        """<cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>""" +
        """</styleSheet>"""
}
