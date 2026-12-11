# RupturaApp — App de Ruptura de Estoque (Redemarket) v1.0

Aplicativo Android (Kotlin) para os gerentes montarem a planilha de ruptura
direto no celular, na loja, sem passar pelo PC. Mesmo visual e mesma base
do ComparaPreço (tema escuro #0A0F1F, cartões, scanner, tela de Ajustes e
atualizador forçado).

Projeto: `workspace/goals/app-de-ruptura-de-estoque/files/projeto-app-ruptura-estoque/projeto-app-ruptura-estoque.docx`
Planilha modelo: `workspace/user/files/RUPTURA_DE_ESTOQUE__1.ods`

## O que a v1 faz

- **Busca**: autocompletar por nome (tolerante a acento, caixa, abreviação
  e ordem das palavras), por código interno e por código de barras
  digitado, e scanner (Google Code Scanner, igual ao ComparaPreço).
- **Lista da ruptura**: cada item já entra com código interno, descrição,
  comprador e código de barras; o gerente só marca o status (lista oficial
  de 14, texto exato da planilha). Duplicata é avisada. Deslizar remove
  (com Desfazer). Item manual ("Produto não cadastrado") já na v1, com
  status NÃO CADASTRADO e sem código interno.
- **Rascunho automático**: fechar e reabrir não perde a lista.
- **Revisão e geração**: totais por comprador e por status; itens sem
  status são listados e o botão Gerar só libera com tudo marcado.
  Gera `RUPTURA_<LOJA>_<AAAA-MM-DD>.ods` no modelo oficial (cabeçalho
  REDE MARKET, loja, data/hora, título, colunas NR° | COMPRADOR |
  CÓD. INTERNO | DESCRIÇÃO DO PRODUTO | STATUS), com VALORES
  preenchidos — sem fórmulas PROCV e sem aba oculta. Depois abre o
  compartilhamento do Android (WhatsApp, e-mail, Drive). Nada é enviado
  sozinho.
- **Histórico**: rupturas geradas, com reenvio e exclusão.
- **Ajustes**: loja padrão do aparelho (default 07-PARATY2), data da
  versão do catálogo em uso, importação de catálogo novo (.ods),
  limpeza de rascunho e de histórico, verificação de atualização.
- **Catálogo local**: SQLite com os 15.254 produtos da aba Planilha1
  (código, comprador, descrição, código de barras; 865 sem EAN
  continuam buscáveis por nome/código). Funciona 100% offline.
- **Atualizador**: verifica `version.json` no GitHub e força a
  atualização quando `force=true`, igual ao ComparaPreço.

## Estrutura

```
RupturaApp/
  version.json                  # versão publicada (v1.0, versionCode 1)
  .github/workflows/build.yml   # CI: compila e publica a release em tags v*
  app/
    build.gradle                # applicationId com.redemarket.ruptura
    src/main/
      AndroidManifest.xml
      assets/
        catalogo.db             # SQLite gerado da Planilha1 (15.254 produtos)
        modelo_ruptura.ods      # template da planilha oficial (sem Planilha1)
      java/com/redemarket/ruptura/
        MainActivity.kt         # Busca + Lista da ruptura
        RevisaoActivity.kt      # Revisão e geração
        HistoricoActivity.kt    # Histórico e reenvio
        AjustesActivity.kt      # Loja padrão, catálogo, importação, limpezas
        ScannerActivity.kt      # Google Code Scanner
        CatalogoDb.kt           # SQLite + busca por nome/código/EAN
        GeradorPlanilha.kt      # .ods no modelo oficial (valores, sem fórmulas)
        ImportadorCatalogo.kt   # importa .ods novo e substitui o catálogo
        RascunhoStore.kt        # rascunho automático (SharedPreferences)
        HistoricoRupturasStore.kt
        Atualizador.kt + UpdateChecker.kt  # atualização forçada via version.json
        Busca.kt Lojas.kt Modelos.kt Dialogos.kt Compartilhar.kt
        EdgeToEdge.kt RupturaApp.kt
      res/                      # tema escuro, cartões e botões do ComparaPreço
  docs/analise/
    gerar_assets.py             # gera catalogo.db + modelo_ruptura.ods da planilha
    sim_testes.py               # simulação dos testes de aceitação T1–T9
    ods_orig/                   # planilha original descompactada (referência)
```

## Publicar (falta fazer — NÃO feito nesta entrega)

1. Criar o repositório no GitHub (nome previsto: `badalipe/RupturaApp` —
   confirmar; o `version.json` e o `UpdateChecker` já apontam para ele).
2. Rodar o workflow "Gerar chave de debug" uma vez (assinatura fixa para
   a atualização por cima funcionar).
3. Push do projeto na `main` (atenção: o `version.json` vai junto, como
   no ComparaPreço — mas ele só aponta para a v1.0 quando a release
   existir).
4. Conferir o CI verde; criar a tag `v1.0` + release com
   `Ruptura-debug.apk`; verificar o APK por download direto antes de
   avisar para abrir o app.
5. Teste de campo numa ronda real, começando pela loja 07-PARATY2.

## Notas

- Sem JDK/Android SDK nesta VM: nada foi compilado localmente. Os XMLs
  foram validados como bem-formados e os testes de aceitação T1–T9 foram
  simulados em Python com os dados reais do catálogo (ver
  `docs/analise/sim_testes.py`).
- O `version.json` e o `UpdateChecker` apontam para o repositório
  `badalipe/RupturaApp`, criado em 2026-12-10: enquanto a release v1.0
  não existir, a verificação de atualização devolve null e o app abre
  normalmente.
- Nenhuma senha ou segredo no código (o app não tem login na v1).
