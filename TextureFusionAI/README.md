# Texture Fusion AI — 1.3.1
Editor Android nativo para bancos de texturas DAT/TOC compatíveis com BC1 e BC3. Sem API paga e sem enviar arquivos ao servidor.

## Uso
1. Abra DAT e TOC do mesmo banco; TXT é opcional para nomes de texturas.
2. Busque e selecione qualquer textura suportada, inclusive veículos, roupas e skins.
3. Ajuste cor, brilho, contraste, saturação e nitidez; compare com a original.
4. Salve o ajuste na seleção ou aplique os controles aos resultados da busca. Importação de PNG substitui os canais de cor, mantendo alfa original.
5. Exporte DAT + TOC em uma pasta nova. O app não sobrescreve o banco original.
6. PNG HD 2× exporta uma imagem separada; a resolução no DAT permanece a original para não alterar metadados externos.

## IA e materiais
A rede neural residual de 16 unidades opera localmente na luminância. Seus pesos são treinados com texturas procedurais originais; não é Real-ESRGAN nem um modelo generativo de texturas. O botão ambientCG abre o catálogo externo CC0 no navegador; a imagem baixada pode ser importada manualmente. Não existe substituição online automática.

## Compatibilidade e testes
O codec valida cabeçalhos, offsets, RLE, mipmaps e dimensões. Mantém os índices de afiliados, preserva alfa BC3 e transparência BC1 e copia integralmente os registros sem seleção. Formatos não reconhecidos/mips inconsistentes são somente preservados. Um teste com arquivos privados do usuário (não incluídos) encontrou 10.723 registros únicos, 10.695 editáveis; modificou 10 registros e verificou 10.713 registros idênticos byte por byte e alfa original nos editados. A execução foi testada em JVM, não dentro do GTA ou de um dispositivo Android.

## Compilação
Android SDK 35, build-tools 35.0.0, Java 17+ e zip. Execute `ANDROID_HOME=/caminho/sdk bash build.sh`. Opcional: `ECJ_JAR` para compilar sem javac. O APK é assinado com a chave de teste configurada no ambiente; chaves privadas não fazem parte do repositório. Use a mesma chave para atualizar sem desinstalar. Não é uma distribuição Play Store.

O código-fonte não inclui arquivos ou texturas do jogo.

# 1.1 — galeria + super-resolução
- Galeria de três colunas, miniaturas carregadas sob demanda usando mips e cache LRU.
- Escolha resolução original, 2× ou 4× por textura; limite 4096 por lado. Pode alterar DAT/TOC, e exporta TXT atualizado quando carregado. O redimensionamento em lote não executa o modelo neural individual.
- Botão **Reconstruir com IA** usa Real-ESRGAN general x4v3, pré-treinado, via ONNX Runtime 1.22.0 CPU ARM64, offline. O resultado x4 é reduzido para x2 quando selecionado. A edição de alfa é baseada na imagem original; em resolução nova a transparência é redimensionada e recomprimida.
- Pesos em distribuição ONNX FP16 de https://huggingface.co/julienkay/Real-ESRGAN-onnx (modelo original BSD-3-Clause, https://github.com/xinntao/Real-ESRGAN). O script fetch_deps.sh baixa o modelo e o AAR, com SHA-256 fixado. Licenças são incluídas no APK. Veja https://github.com/microsoft/onnxruntime.
- Teste JVM: 10.695 registros válidos; após mudar a resolução de 3 registros (128×128→256×256, 256×256→512×512 e 128×64→512×256), 10.720 registros restantes permaneceram idênticos byte por byte. TXT e mipmaps revalidados. Inferência ONNX CPU real em textura de 128×128 → 512×512 validada separadamente. A execução no GTA e no telefone está pendente.
- APK ARM64 assinado com a mesma chave da 1.0. A compatibilidade de resolução alterada no jogo é experimental; mantenha backup.

# 1.2 — exportação de banco em PNG
- Botão **EXPORTAR TODOS OS PNGs** logo abaixo da galeria.
- Decodifica todos os registros únicos compatíveis do banco carregado; mantém resolução e canais RGBA originais, sem IA, filtros ou ajustes.
- Usa os nomes do TXT, quando fornecido, ou os índices. Nomes inválidos para sistema de arquivos são sanitizados e duplicatas recebem sufixo.
- Armazena cada PNG em uma nova pasta escolhida com o seletor Android, mais `_indice.csv` com nomes, dimensões e eventuais falhas. Cancelamento conserva os PNGs concluídos.
- Teste completo em JVM com os arquivos privados do usuário: 10.695 PNGs codificados, 28 registros não suportados preservados/ignorados, 31 PNGs reabertos e verificados pixel a pixel, sem colisões de nomes. Nenhum dado do jogo publicado no repositório.
- A chave de assinatura anterior não estava disponível após a reinicialização do ambiente. A 1.2 usa um identificador independente (`br.com.texturefusion.editor`) e uma nova chave de assinatura mantida fora do repositório. Pode coexistir com a 1.1; não é uma atualização no mesmo pacote. A chave nova deve ser reutilizada para as futuras versões.

# 1.3 — substituição em lote por nome e comparação
- Importe DAT, TOC e TXT do banco de destino. Use **Substituir em lote • Pasta PNG** e selecione a pasta com os PNGs. A leitura é local e não recursiva.
- Cruza nomes exatos sem distinguir maiúsculas/minúsculas. Usa `_indice.csv` da exportação da 1.2 para recuperar nomes originais, inclusive nomes sanitizados. Não adivinha índices e nunca troca candidatos ambíguos.
- Mostra correspondências, registros sem substituição e PNGs não utilizados, com pesquisa e comparação lado a lado sob demanda. A comparação passa pela mesma compressão BC do arquivo exportado.
- A resolução HD original do PNG é usada quando o fator inteiro e potência de dois é compatível; caso contrário mantém as dimensões originais. Texturas com proporção diferente, nomes duplicados, formatos incompatíveis ou PNGs ilegíveis são preservadas. Transparência original por padrão; opção de usar alfa do PNG.
- Após confirmação, cria uma cópia independente do banco em nova pasta, atualiza TXT quando necessário e grava `relatorio_substituicao.csv`. Falha numa textura preserva aquele registro, sem cancelar o restante; cancelamento aborta a cópia.
- Teste em JVM com banco do usuário: três nomes encontrados, dois PNGs substituídos, uma falha simulada preservada, um PNG sem destino, 10.721 registros intactos. As prévias BC coincidiram pixel a pixel com o arquivo exportado. Nenhuma textura privada foi publicada.
- APK ARM64 com mesmo pacote e assinatura da 1.2. A execução no dispositivo e no jogo ainda precisa ser validada.

# 1.3.1 — compatibilidade com o seletor de arquivos Android
- A importação individual não filtra mais por MIME de imagem; o conteúdo é validado na decodificação.
- Subpastas e arquivos criados por SAF são normalizados para URIs da árvore de permissões selecionada. Evita perda de acesso quando um provedor retorna URI de documento isolado.
- A extração PNG informa também a contagem de imagens visíveis pela consulta Android ao diretório, quando suportada pelo provedor.
- Assinatura e pacote mantidos da 1.2/1.3. Compilação e assinatura verificadas; comportamento específico do provedor do aparelho ainda não testado.

# 1.3.2 — leitura direta de PNGs
- O seletor Android pode omitir arquivos reais em pastas grandes ou não indexadas. Importação individual e lote oferecem também um navegador interno com contagem real de PNGs e leitura direta do armazenamento compartilhado.
- A leitura direta requer autorização explícita de acesso a todos os arquivos (Android 11+) ou leitura do armazenamento (Android 8–10). O seletor Android permanece disponível sem essa permissão adicional. A seleção direta permite navegar no armazenamento interno e começa em Downloads ou na última pasta utilizada. Não altera os PNGs originais.
- O relatório indica o método de leitura, mostra motivos de não correspondência por padrão quando não há correspondências e sempre exibe Executar (n); com zero, não exporta nem altera o banco.
- Teste JVM: dez nomes fornecidos pelo usuário reconhecidos exatamente no banco privado, dez arquivos enumerados diretamente, cabeçalhos e proporções válidos. Regressão de substituição passou com 10.721 registros preservados byte a byte. Nenhum arquivo de jogo incluído no repositório. A autorização e o navegador no aparelho ainda precisam ser testados.
