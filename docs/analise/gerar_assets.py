#!/usr/bin/env python3
"""Gera os assets do RupturaApp a partir da planilha oficial.

Entrada: ~/workspace/user/files/RUPTURA_DE_ESTOQUE__1.ods
Saídas:
  - app/src/main/assets/catalogo.db   (SQLite: produtos + catalogo_info)
  - app/src/main/assets/modelo_ruptura.ods (template p/ geração: sem
    Planilha1, sem linhas de dados, sem fórmulas pendentes)
"""
import re
import sqlite3
import unicodedata
import zipfile
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path.home() / "workspace" / "RupturaApp"
ODS = Path.home() / "workspace" / "user" / "files" / "RUPTURA_DE_ESTOQUE__1.ods"
ASSETS = ROOT / "app" / "src" / "main" / "assets"
ASSETS.mkdir(parents=True, exist_ok=True)

T = "{urn:oasis:names:tc:opendocument:xmlns:table:1.0}"
X = "{urn:oasis:names:tc:opendocument:xmlns:text:1.0}"
OFFICE = "{urn:oasis:names:tc:opendocument:xmlns:office:1.0}"
META = "{urn:oasis:names:tc:opendocument:xmlns:meta:1.0}"
DC = "http://purl.org/dc/elements/1.1/"


def normalizar(s: str) -> str:
    """Espelho exato de Busca.normalizar() em Kotlin: maiúsculas, sem
    acento, '*' vira espaço, resto vira espaço, espaços colapsados."""
    s = unicodedata.normalize("NFD", s or "")
    s = "".join(c for c in s if unicodedata.category(c) != "Mn")
    s = s.upper().replace("*", " ")
    s = re.sub(r"[^A-Z0-9 ]+", " ", s)
    return re.sub(r" +", " ", s).strip()


def cells(row):
    return ["".join(p.text or "" for p in c.iter(X + "p"))
            for c in row.findall(T + "table-cell")]


def main():
    z = zipfile.ZipFile(ODS)
    content = z.read("content.xml")
    # Registra os prefixos originais para a serialização não trocar os nomes.
    for prefix, uri in re.findall(rb'xmlns:([a-zA-Z0-9]+)="([^"]+)"', content[:4000]):
        ET.register_namespace(prefix.decode(), uri.decode())
    ET.register_namespace("", "urn:oasis:names:tc:opendocument:xmlns:office:1.0")

    root = ET.fromstring(content)
    planilha1 = None
    ruptura = None
    for tbl in root.iter(T + "table"):
        if tbl.get(T + "name") == "Planilha1":
            planilha1 = tbl
        elif tbl.get(T + "name") == "RUPTURA":
            ruptura = tbl
    assert planilha1 is not None and ruptura is not None

    # ---------- Catálogo -> SQLite ----------
    produtos = []
    for row in planilha1.findall(T + "table-row"):
        c = cells(row)
        if not c or not c[0].strip():
            continue
        codigo = c[0].strip()
        comprador = c[1].strip() if len(c) > 1 else ""
        descricao = c[2].strip() if len(c) > 2 else ""
        ean = c[3].strip() if len(c) > 3 else ""
        produtos.append((codigo, comprador, descricao, ean, normalizar(descricao)))
    assert len(produtos) == 15254, f"esperava 15254, achei {len(produtos)}"
    assert len({p[0] for p in produtos}) == 15254, "código interno duplicado!"

    meta_xml = ET.fromstring(z.read("meta.xml"))
    dc_date = ""
    for el in meta_xml.iter("{" + DC + "}date"):
        dc_date = (el.text or "")[:10]
    db_path = ASSETS / "catalogo.db"
    if db_path.exists():
        db_path.unlink()
    db = sqlite3.connect(db_path)
    db.execute("CREATE TABLE produtos (codigo TEXT PRIMARY KEY, comprador TEXT NOT NULL,"
               " descricao TEXT NOT NULL, ean TEXT NOT NULL DEFAULT '', busca TEXT NOT NULL)")
    db.execute("CREATE INDEX idx_produtos_busca ON produtos(busca)")
    db.execute("CREATE INDEX idx_produtos_ean ON produtos(ean)")
    db.execute("CREATE TABLE catalogo_info (chave TEXT PRIMARY KEY, valor TEXT NOT NULL)")
    db.executemany("INSERT INTO produtos VALUES (?,?,?,?,?)", produtos)
    db.executemany("INSERT INTO catalogo_info VALUES (?,?)", [
        ("versao_data", dc_date or "2026-07-16"),
        ("origem", "RUPTURA_DE_ESTOQUE__1.ods"),
        ("total", str(len(produtos))),
    ])
    db.commit()
    n = db.execute("SELECT COUNT(*) FROM produtos").fetchone()[0]
    sem_ean = db.execute("SELECT COUNT(*) FROM produtos WHERE ean=''").fetchone()[0]
    print(f"catalogo.db: {n} produtos, {sem_ean} sem EAN, versao_data={dc_date}")
    db.close()

    # ---------- Template .ods: sem Planilha1, sem linhas de dados ----------
    parent = None
    for p in root.iter():
        for child in list(p):
            if child is planilha1:
                parent = p
    assert parent is not None
    parent.remove(planilha1)

    filhos = list(ruptura)
    linhas = [f for f in filhos if f.tag == T + "table-row"]
    print(f"RUPTURA: {len(linhas)} linhas no modelo; mantendo as 4 do cabeçalho")
    for row in linhas[4:]:
        ruptura.remove(row)
    # ---------- Limpeza de referências à Planilha1 removida ----------
    # A validação val2 (status) tinha base-cell-address="Planilha1.D5",
    # resquício do arquivo original. A condição é uma lista embutida, não
    # um intervalo, então a base pode ser qualquer célula da RUPTURA —
    # aponta para a coluna de status (E5).
    for v in root.iter(T + "content-validation"):
        base = v.get(T + "base-cell-address") or ""
        if base.startswith("Planilha1."):
            v.set(T + "base-cell-address", "RUPTURA." + base.split(".", 1)[1])
    # O estilo ta2 era a tabela oculta da Planilha1; sem a aba ele fica
    # órfão. Só remove se nenhuma tabela o usa.
    S = "{urn:oasis:names:tc:opendocument:xmlns:style:1.0}"
    assert not any(
        t.get(T + "style-name") == "ta2" for t in root.iter(T + "table")
    ), "alguma tabela ainda usa o estilo ta2"
    for estilos in root.iter(OFFICE + "automatic-styles"):
        for st in list(estilos):
            if st.get(S + "name") == "ta2":
                estilos.remove(st)
    content_new = ET.tostring(root, encoding="UTF-8", xml_declaration=True)

    # A Planilha1 tem duas entradas em settings.xml (posição do cursor
    # na view e CodeName no ScriptConfiguration). NÃO basta renomear
    # para RUPTURA — isso duplicaria a entrada da RUPTURA e o
    # LibreOffice recusa abrir o arquivo. Remove as duas entradas; a
    # tabela ativa já é RUPTURA no original.
    settings = z.read("settings.xml").decode("utf-8")
    settings, n = re.subn(
        r'<config:config-item-map-entry config:name="Planilha1">.*?</config:config-item-map-entry>',
        "", settings, flags=re.DOTALL)
    assert n == 2, f"esperava 2 entradas Planilha1 em settings.xml, achei {n}"
    assert "Planilha1" not in settings
    print("settings.xml: entradas da Planilha1 removidas")
    # A página-mestra da Planilha1 fica órfã em styles.xml sem o estilo
    # ta2 que a referenciava — remove junto (elemento com filhos).
    styles = z.read("styles.xml").decode("utf-8")
    styles, n = re.subn(
        r'<style:master-page style:name="PageStyle_5f_Planilha1".*?</style:master-page>',
        "", styles, count=1, flags=re.DOTALL)
    assert n == 1, "página-mestra PageStyle_5f_Planilha1 não encontrada"
    assert "PageStyle_5f_Planilha1" not in styles
    # O layout de página Mpm3 só era usado por essa página-mestra.
    if 'style:page-layout-name="Mpm3"' not in styles:
        styles, n2 = re.subn(
            r'<style:page-layout style:name="Mpm3".*?</style:page-layout>',
            "", styles, count=1, flags=re.DOTALL)
        assert n2 == 1, "layout Mpm3 não encontrado para remover"
    meta = z.read("meta.xml").decode("utf-8").replace('table-count="2"', 'table-count="1"')

    out_path = ASSETS / "modelo_ruptura.ods"
    mimetype = z.read("mimetype")
    with zipfile.ZipFile(out_path, "w") as out:
        out.writestr(zipfile.ZipInfo("mimetype"), mimetype,
                     compress_type=zipfile.ZIP_STORED)
        for info in z.infolist():
            if info.filename in ("mimetype", "content.xml", "settings.xml",
                                 "meta.xml", "styles.xml"):
                continue
            out.writestr(info.filename, z.read(info.filename),
                         compress_type=zipfile.ZIP_DEFLATED)
        out.writestr("content.xml", content_new, compress_type=zipfile.ZIP_DEFLATED)
        out.writestr("styles.xml", styles.encode("utf-8"),
                     compress_type=zipfile.ZIP_DEFLATED)
        out.writestr("settings.xml", settings.encode("utf-8"),
                     compress_type=zipfile.ZIP_DEFLATED)
        out.writestr("meta.xml", meta.encode("utf-8"),
                     compress_type=zipfile.ZIP_DEFLATED)
    print(f"modelo_ruptura.ods: {out_path.stat().st_size} bytes")

    # ---------- Verificação do template ----------
    z2 = zipfile.ZipFile(out_path)
    r2 = ET.fromstring(z2.read("content.xml"))
    nomes = [t.get(T + "name") for t in r2.iter(T + "table")]
    print("abas no template:", nomes)
    assert nomes == ["RUPTURA"], nomes
    for t in r2.iter(T + "table"):
        rows = t.findall(T + "table-row")
        print(f"  RUPTURA: {len(rows)} linhas")
        assert len(rows) == 4
    vals = [v.get(T + "name") for v in r2.iter(T + "content-validation")]
    print("validações no template:", vals)
    assert "val1" in vals and "val2" in vals
    print("OK — assets gerados e verificados.")


if __name__ == "__main__":
    main()
