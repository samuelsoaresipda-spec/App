# Texture Fusion AI — 1.0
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
