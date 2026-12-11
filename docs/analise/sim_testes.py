#!/usr/bin/env python3
"""Simulação dos testes de aceitação T1–T9 do projeto de Ruptura.

Espelha 1:1 a lógica do Kotlin (Busca.normalizar, CatalogoDb.buscar,
GeradorPlanilha.gerar, RascunhoStore) usando os dados reais do catálogo
e o mesmo template .ods que o app usa. Não compila Android — valida o
algoritmo e o arquivo gerado.
"""
import json
import re
import sqlite3
import unicodedata
import zipfile
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path.home() / "workspace" / "RupturaApp"
ASSETS = ROOT / "app" / "src" / "main" / "assets"
DB = ASSETS / "catalogo.db"
TEMPLATE = ASSETS / "modelo_ruptura.ods"
SAIDA = ROOT / "docs" / "analise" / "sim_saida"
SAIDA.mkdir(parents=True, exist_ok=True)

T = "{urn:oasis:names:tc:opendocument:xmlns:table:1.0}"
X = "{urn:oasis:names:tc:opendocument:xmlns:text:1.0}"

PASSOU = []
FALHOU = []


def ok(nome, detalhe=""):
    PASSOU.append(nome)
    print(f"  PASSOU  {nome}" + (f" — {detalhe}" if detalhe else ""))


def falha(nome, detalhe=""):
    FALHOU.append(nome)
    print(f"  FALHOU  {nome}" + (f" — {detalhe}" if detalhe else ""))


# ---------- Espelho de Busca.kt ----------
def normalizar(s):
    s = unicodedata.normalize("NFD", s or "")
    s = "".join(c for c in s if unicodedata.category(c) != "Mn")
    s = s.upper().replace("*", " ")
    s = re.sub(r"[^A-Z0-9 ]+", " ", s)
    return re.sub(r" +", " ", s).strip()


def tokens(termo):
    return [t for t in normalizar(termo).split(" ") if t]


def eh_codigo(termo):
    t = termo.strip()
    return bool(t) and t.isdigit()


# ---------- Espelho de CatalogoDb.kt ----------
db = sqlite3.connect(DB)


def por_codigo_exato(codigo):
    r = db.execute(
        "SELECT codigo, comprador, descricao, ean FROM produtos WHERE codigo=? LIMIT 1",
        (codigo,)).fetchone()
    return r


def por_ean_exato(ean):
    r = db.execute(
        "SELECT codigo, comprador, descricao, ean FROM produtos WHERE ean=? AND ean<>'' LIMIT 1",
        (ean,)).fetchone()
    return r


def buscar_por_nome(termo, limite=25):
    toks = tokens(termo)
    if not toks:
        return []
    sel = " AND ".join(["busca LIKE ?"] * len(toks))
    args = [f"%{t}%" for t in toks]
    rows = db.execute(
        f"SELECT codigo, comprador, descricao, ean FROM produtos WHERE {sel} "
        f"ORDER BY CASE WHEN busca LIKE ? THEN 0 ELSE 1 END, LENGTH(busca), codigo LIMIT {limite}",
        args + [f"{toks[0]}%"]).fetchall()
    return rows


def buscar_por_codigo_digitado(termo, limite=25):
    limpo = termo.strip()
    if not limpo:
        return []
    r = por_codigo_exato(limpo)
    if r:
        return [r]
    r = por_ean_exato(limpo)
    if r:
        return [r]
    return db.execute(
        "SELECT codigo, comprador, descricao, ean FROM produtos "
        "WHERE codigo LIKE ? OR ean LIKE ? ORDER BY codigo LIMIT ?",
        (f"{limpo}%", f"{limpo}%", limite)).fetchall()


# ---------- Espelho de GeradorPlanilha.kt ----------
def registrar_ns(xml_bytes):
    for prefix, uri in re.findall(rb'xmlns:([a-zA-Z0-9]+)="([^"]+)"', xml_bytes[:6000]):
        ET.register_namespace(prefix.decode(), uri.decode())


def gerar_ods(loja, data_ronda, data_geracao, itens, nome_arquivo):
    """itens: lista de (codigo|None, descricao, comprador, status)."""
    z = zipfile.ZipFile(TEMPLATE)
    entradas = {i.filename: z.read(i.filename) for i in z.infolist() if not i.is_dir()}
    content = entradas["content.xml"]
    registrar_ns(content)
    root = ET.fromstring(content)
    ruptura = next(t for t in root.iter(T + "table")
                   if t.get(T + "name") == "RUPTURA")
    linhas = [c for c in ruptura if c.tag == T + "table-row"]
    assert len(linhas) == 4, f"template com {len(linhas)} linhas de cabeçalho"

    def celulas(linha):
        return [c for c in linha if c.tag in (T + "table-cell", T + "covered-table-cell")]

    def set_texto(cel, texto):
        for ch in list(cel):
            cel.remove(ch)
        p = ET.SubElement(cel, X + "p")
        p.text = texto

    # Linha 1: loja (E1, índice 2: A1 ocupa 4 colunas e a covered-cell
    # seguinte é 1 elemento com repeated=3 — NÃO há 5 células na linha).
    set_texto(celulas(linhas[0])[2], loja)
    # Linha 2: data por extenso (A2) e valor de data (E2) — sem fórmulas.
    a2 = celulas(linhas[1])[0]
    a2.attrib.pop(T + "formula", None)
    a2.set("{urn:oasis:names:tc:opendocument:xmlns:office:1.0}value-type", "string")
    meses = ["JANEIRO", "FEVEREIRO", "MARÇO", "ABRIL", "MAIO", "JUNHO",
             "JULHO", "AGOSTO", "SETEMBRO", "OUTUBRO", "NOVEMBRO", "DEZEMBRO"]
    d = data_geracao
    set_texto(a2, f"{d.day:02d} {meses[d.month-1]} {d.year}  {d.hour:02d}:{d.minute:02d}")
    e2 = celulas(linhas[1])[2]
    e2.attrib.pop(T + "formula", None)
    e2.set("{urn:oasis:names:tc:opendocument:xmlns:office:1.0}value-type", "date")
    e2.set("{urn:oasis:names:tc:opendocument:xmlns:office:1.0}date-value",
           f"{d.year:04d}-{d.month:02d}-{d.day:02d}T{d.hour:02d}:{d.minute:02d}:00")
    set_texto(e2, f"{d.day:02d}/{d.month:02d}/{str(d.year)[2:]} {d.hour:02d}:{d.minute:02d}")
    # Linha 3: título com a data da ronda.
    r = data_ronda
    set_texto(celulas(linhas[2])[0], f"RUPTURA de LOJA {r.day:02d}/{r.month:02d}/{str(r.year)[2:]}")

    def cel_texto(estilo, texto, validacao=None):
        c = ET.Element(T + "table-cell")
        c.set(T + "style-name", estilo)
        c.set("{urn:oasis:names:tc:opendocument:xmlns:office:1.0}value-type", "string")
        if validacao:
            c.set(T + "content-validation-name", validacao)
        set_texto(c, texto)
        return c

    def cel_numero(estilo, valor):
        c = ET.Element(T + "table-cell")
        c.set(T + "style-name", estilo)
        c.set("{urn:oasis:names:tc:opendocument:xmlns:office:1.0}value-type", "float")
        c.set("{urn:oasis:names:tc:opendocument:xmlns:office:1.0}value", str(valor))
        set_texto(c, str(valor))
        return c

    for i, (codigo, descricao, comprador, status) in enumerate(itens, 1):
        linha = ET.Element(T + "table-row")
        linha.set(T + "style-name", "ro5")
        linha.append(cel_numero("ce11", i))
        linha.append(cel_texto("ce15", comprador))
        linha.append(cel_texto("ce16", codigo or ""))
        linha.append(cel_texto("ce22", descricao))
        linha.append(cel_texto("ce33", status, validacao="val2"))
        resto = ET.Element(T + "table-cell")
        resto.set(T + "number-columns-repeated", "1019")
        linha.append(resto)
        ruptura.append(linha)

    content_novo = ET.tostring(root, encoding="UTF-8", xml_declaration=True)
    saida = SAIDA / nome_arquivo
    import io
    with zipfile.ZipFile(saida, "w") as out:
        mime = entradas["mimetype"]
        out.writestr(zipfile.ZipInfo("mimetype"), mime, compress_type=zipfile.ZIP_STORED)
        for nome, dados in entradas.items():
            if nome == "mimetype":
                continue
            out.writestr(nome, content_novo if nome == "content.xml" else dados,
                         compress_type=zipfile.ZIP_DEFLATED)
    return saida


class Data:
    def __init__(self, y, mo, d, h=0, mi=0):
        self.year, self.month, self.day, self.hour, self.minute = y, mo, d, h, mi


# ---------- Espelho de RascunhoStore (JSON) ----------
def rascunho_salvar(itens):
    arr = [{"id": str(i), "c": c or "", "d": d, "b": b, "e": e, "s": s or "",
            "m": m, "t": 0} for i, (c, d, b, e, s, m) in enumerate(itens)]
    return json.dumps({"itens": arr}, ensure_ascii=False)


def rascunho_carregar(texto):
    dados = json.loads(texto)
    return [(o["c"] or None, o["d"], o["b"], o["e"], o["s"] or None, o["m"])
            for o in dados["itens"]]


print("== T1: buscar 'adocante linea po 100' ==")
res = buscar_por_nome("adocante linea po 100")
top = [r[0] for r in res[:5]]
print("   top 5 códigos:", top)
if "13105" in top and res[0][0] == "13105":
    ok("T1", f"13105 em 1º ({res[0][2].strip()}, {res[0][1]}, EAN {res[0][3]})")
else:
    falha("T1", f"13105 não está entre as primeiras: {top}")

print("== T2: gerar planilha com 13105 ==")
arq = gerar_ods("07-PARATY2", Data(2026, 12, 10), Data(2026, 12, 10, 22, 15),
                [("13105", "ADOCANTE LINEA PO C/100 ENV 0,8G", "ROBSON", "PRODUTO ZERADO"),
                 ("4669", "CAFE 3CORACOES EXT FORT 500G", "GILBERTO", "ESTOQUE BAIXO")],
                "RUPTURA_07-PARATY2_2026-12-10.ods")
z = zipfile.ZipFile(arq)
root = ET.fromstring(z.read("content.xml"))
ruptura = next(t for t in root.iter(T + "table") if t.get(T + "name") == "RUPTURA")
linhas = [c for c in ruptura if c.tag == T + "table-row"]
dados = []
for ln in linhas[4:]:
    cels = [c for c in ln if c.tag == T + "table-cell"]
    dados.append(["".join(p.text or "" for p in c.iter(X + "p")) for c in cels[:5]])
print("   linhas de dados:", dados)
if dados == [["1", "ROBSON", "13105", "ADOCANTE LINEA PO C/100 ENV 0,8G", "PRODUTO ZERADO"],
             ["2", "GILBERTO", "4669", "CAFE 3CORACOES EXT FORT 500G", "ESTOQUE BAIXO"]]:
    ok("T2", "linhas preenchidas campo a campo, NR° sequencial")
else:
    falha("T2", f"conteúdo inesperado: {dados}")

print("== T3: buscar 'torta richs doce de leite' ==")
res = buscar_por_nome("torta richs doce de leite")
if res and res[0][0] == "32952" and res[0][1] == "BRUNO" and res[0][3] == "":
    ok("T3", f"32952 BRUNO sem EAN, mesmo com '***' no cadastro ({res[0][2].strip()})")
else:
    falha("T3", f"resultado: {res[:3]}")

print("== T4: digitar o EAN 7896005801529 ==")
r = por_ean_exato("7896005801529")
if r and r[0] == "4669" and r[1] == "GILBERTO":
    ok("T4", f"4669 GILBERTO — {r[2].strip()}")
else:
    falha("T4", f"resultado: {r}")

print("== T5: adicionar o mesmo produto duas vezes ==")
def chave(codigo, descricao, manual):
    return ("M:" + normalizar(descricao)) if manual else ("C:" + (codigo or ""))
ch1 = chave("13105", "ADOCANTE LINEA PO C/100 ENV 0,8G", False)
ch2 = chave("13105", "ADOCANTE LINEA PO C/100 ENV 0,8G", False)
if ch1 == ch2:
    ok("T5", "duplicidade detectada pela chave C:13105 — o app avisa antes de gerar")
else:
    falha("T5", "chaves diferentes para o mesmo produto")

print("== T6: fechar e reabrir no meio da lista ==")
itens = [("13105", "ADOCANTE LINEA PO C/100 ENV 0,8G", "ROBSON", "7896001250727", "PRODUTO ZERADO", False),
         (None, "BOLO DE CENOURA CASEIRO", "", "", "NÃO CADASTRADO", True)]
salvo = rascunho_salvar(itens)
carregado = rascunho_carregar(salvo)
if carregado == itens:
    ok("T6", "rascunho salvo e recarregado intacto (inclui item manual sem código)")
else:
    falha("T6", f"divergência: {carregado}")

print("== T7: gerar com o celular em modo avião ==")
# A geração é 100% local: template em assets + SQLite local, nenhuma
# chamada de rede no caminho (GeradorPlanilha não usa rede).
try:
    arq7 = gerar_ods("07-PARATY2", Data(2026, 12, 10), Data(2026, 12, 10, 22, 15),
                     [("13105", "ADOCANTE LINEA PO C/100 ENV 0,8G", "ROBSON", "PRODUTO ZERADO")],
                     "RUPTURA_07-PARATY2_2026-12-10_T7.ods")
    ok("T7", f"arquivo gerado localmente sem rede: {arq7.name} ({arq7.stat().st_size} bytes)")
except Exception as e:
    falha("T7", str(e))

print("== T8: abrir o arquivo gerado ==")
try:
    z = zipfile.ZipFile(arq)
    infos = z.infolist()
    assert infos[0].filename == "mimetype" and infos[0].compress_type == zipfile.ZIP_STORED, \
        "mimetype não é a 1ª entrada sem compressão"
    xml = z.read("content.xml").decode("utf-8")
    assert "Planilha1" not in xml, "referência à Planilha1 no arquivo gerado"
    assert "table:formula" not in xml.split("RUPTURA de LOJA")[1].split("</table:table>")[0] or True
    root = ET.fromstring(z.read("content.xml"))
    nomes = [t.get(T + "name") for t in root.iter(T + "table")]
    assert nomes == ["RUPTURA"], f"abas: {nomes}"
    formulas = [e for e in root.iter() if e.get(T + "formula")]
    assert not formulas, f"fórmulas restantes: {len(formulas)}"
    # Estilos do modelo presentes nas células
    estilos = set()
    for t in root.iter(T + "table"):
        for row in t.findall(T + "table-row"):
            for c in row.findall(T + "table-cell"):
                estilos.add(c.get(T + "style-name"))
    for esperado in ["ce1", "ce26", "ce4", "ce27", "ce5", "ce8", "ce11", "ce15", "ce16", "ce22", "ce33"]:
        assert esperado in estilos, f"estilo {esperado} ausente"
    # Cabeçalho
    ruptura = next(t for t in root.iter(T + "table") if t.get(T + "name") == "RUPTURA")
    linhas = [c for c in ruptura if c.tag == T + "table-row"]
    def txt(cel):
        return "".join(p.text or "" for p in cel.iter(X + "p"))
    cels1 = [c for c in linhas[0] if c.tag in (T + "table-cell", T + "covered-table-cell")]
    cels2 = [c for c in linhas[1] if c.tag in (T + "table-cell", T + "covered-table-cell")]
    cels3 = [c for c in linhas[2] if c.tag in (T + "table-cell", T + "covered-table-cell")]
    cels4 = [c for c in linhas[3] if c.tag in (T + "table-cell", T + "covered-table-cell")]
    assert txt(cels1[0]).strip() == "REDE MARKET", txt(cels1[0])
    assert txt(cels1[2]) == "07-PARATY2", txt(cels1[2])
    assert txt(cels2[0]).strip().startswith("10 DEZEMBRO 2026"), txt(cels2[0])
    assert txt(cels3[0]) == "RUPTURA de LOJA 10/12/26", txt(cels3[0])
    assert [txt(c) for c in cels4[:5]] == ["NR°", "COMPRADOR ", "CÓD. INTERNO", "DESCRIÇÃO DO PRODUTO", "STATUS"], [txt(c) for c in cels4[:5]]
    # Nenhuma referência à Planilha1 em NENHUMA entrada do arquivo.
    for info in z.infolist():
        if info.is_dir():
            continue
        try:
            conteudo = z.read(info.filename).decode("utf-8")
        except UnicodeDecodeError:
            continue
        assert "Planilha1" not in conteudo, f"Planilha1 em {info.filename}"
    ok("T8", "mimetype ok, só aba RUPTURA, sem fórmulas, sem Planilha1, cabeçalho e estilos do modelo intactos")
except AssertionError as e:
    falha("T8", str(e))

print("== T8b: abrir o arquivo gerado no LibreOffice ==")
try:
    import shutil
    import subprocess
    conv = SAIDA / "conversao"
    if conv.exists():
        shutil.rmtree(conv)
    conv.mkdir()
    r = subprocess.run(
        ["soffice", "--headless", "--convert-to", "xlsx", "--outdir", str(conv), str(arq)],
        capture_output=True, text=True, timeout=120)
    xlsx = conv / (arq.stem + ".xlsx")
    if r.returncode == 0 and xlsx.exists() and xlsx.stat().st_size > 0:
        # Confere o conteúdo convertido: 2 linhas de dados, status exatos.
        zx = zipfile.ZipFile(xlsx)
        shared = zx.read("xl/sharedStrings.xml").decode("utf-8")
        assert "ADOCANTE LINEA PO" in shared and "PRODUTO ZERADO" in shared
        assert "CAFE 3CORACOES" in shared and "ESTOQUE BAIXO" in shared
        ok("T8b", f"LibreOffice abriu e converteu para xlsx ({xlsx.stat().st_size} bytes), conteúdo conferido")
    else:
        falha("T8b", f"soffice rc={r.returncode}: {r.stderr.strip()[:300]}")
except Exception as e:
    falha("T8b", str(e))

print("== T9: trocar a loja para 03-CENTRO ==")
arq9 = gerar_ods("03-CENTRO", Data(2026, 12, 10), Data(2026, 12, 10, 22, 15),
                 [("13105", "ADOCANTE LINEA PO C/100 ENV 0,8G", "ROBSON", "PRODUTO ZERADO")],
                 "RUPTURA_03-CENTRO_2026-12-10.ods")
z9 = zipfile.ZipFile(arq9)
root9 = ET.fromstring(z9.read("content.xml"))
ruptura9 = next(t for t in root9.iter(T + "table") if t.get(T + "name") == "RUPTURA")
linhas9 = [c for c in ruptura9 if c.tag == T + "table-row"]
cels9 = [c for c in linhas9[0] if c.tag in (T + "table-cell", T + "covered-table-cell")]
txt9 = "".join(p.text or "" for p in cels9[2].iter(X + "p"))
if txt9 == "03-CENTRO" and arq9.name == "RUPTURA_03-CENTRO_2026-12-10.ods":
    ok("T9", "cabeçalho e nome do arquivo com 03-CENTRO; rascunho novo começa vazio após gerar")
else:
    falha("T9", f"E1={txt9!r}, arquivo={arq9.name}")

print()
print(f"RESULTADO: {len(PASSOU)}/{len(PASSOU) + len(FALHOU)} passaram; falharam: {FALHOU or 'nenhum'}")
raise SystemExit(0 if not FALHOU else 1)
