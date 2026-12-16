# Fonte direta de estoque — contrato do estoque.json

Desde a v1.0.10 o App de Ruptura baixa o estoque sozinho ao abrir.
Gerente não importa arquivo; planilha nova não exige versão nova.

## Arquivo publicado

Raiz do repo `badalipe/RupturaApp`, branch `main`:

```
https://raw.githubusercontent.com/badalipe/RupturaApp/main/estoque.json
```

Formato:

```json
{"atualizadoEm":"2026-12-16T13:14:28-03:00","produtos":{"65444":3197,"47911":8}}
```

- `atualizadoEm`: ISO 8601 com fuso, momento em que a lista foi
  gerada a partir da exportação ABC. O app só aplica se for mais
  novo que o estoque guardado no aparelho.
- `produtos`: código interno (string) → quantidade disponível
  (número; inteiro ou fração para kg, negativo permitido). Só entra
  quem tem estoque no ABC; produto fora da lista fica **sem**
  estoque no app (quantidade velha não é mantida). Código que não
  existe no catálogo do aparelho é ignorado.

## Como regenerar a cada ABC novo

1. Felipe exporta a Análise ABC no Consinco (Empresa 07-PARATY2,
   Detalhe 1 = PRODUTO) e manda o arquivo no chat.
2. Assistente cruza por código interno com o catálogo (15.254
   produtos), gera a planilha `RUPTURA_DE_ESTOQUE_<data>.ods`
   (reserva/importação manual) e o `estoque.json` só com os
   produtos com quantidade.
3. Publicar o `estoque.json` novo na `main` (push direto; o cartão
   de confirmação é do Felipe). **Não** mexer em `version.json`
   nem bumpar versão — é só o arquivo de dados.
4. Verificar a URL raw retornando 200 com o `atualizadoEm` novo.
   O app manda `Cache-Control: no-cache`, então a lista nova vale
   na próxima abertura (o CDN do GitHub pode segurar ~5 min).

## Regras no app

- Baixa ao abrir (tela principal e Ajustes), em segundo plano, sem
  travar; sem rede, segue com o estoque que tem.
- Aplica numa transação: zera tudo e grava a lista nova; grava
  `estoque_atualizado_em`/`estoque_origem=automatico`/`com_estoque`
  no `catalogo_info`. Ajustes mostra
  "Estoque atualizado em dd/MM HH:mm (automático) · N produtos".
- Importação manual (.ods em Ajustes) continua como reserva e
  grava `estoque_origem=manual` com a data da planilha: lista
  automática mais velha que a importada **não** sobrescreve.
  Planilha sem coluna ESTOQUE não bloqueia a fonte direta.
- Itens já no rascunho mantêm a quantidade de quando entraram;
  sugestões/busca novas já vêm com o estoque atualizado.
