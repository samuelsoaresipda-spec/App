# GimbalTrack

Rastreio de alvo + controle suave do gimbal (protocolo extraído do app base), usando a
**câmera Leica do Xiaomi** via captura de tela.

## Gerar o APK (sem Android Studio)
1. Crie um repositório no GitHub e envie todos os arquivos desta pasta.
2. Aba **Actions** → **Build APK** → aguarde (~5 min).
3. Baixe o artefato **GimbalTrack-apk** e instale `app-debug.apk`.

## Usar
1. Abra o app → **Conectar ao gimbal** (ligue o gimbal; feche o Hohem Joy antes).
2. **Teste de direção**: segure ▶ ◀ ▲ ▼. Se a câmera for para o lado errado, marque *Inverter*;
   se pan/tilt estiverem trocados, marque *Trocar eixos*; se nada mexer, tente *Comando 0x6E*.
3. **Iniciar rastreio** → permita captura de **tela inteira** (ou só do app da câmera).
4. Na câmera, toque em **◎ Alvo**, desenhe um retângulo no alvo e grave pelo botão da câmera.

## Como evita perder o alvo e o "rastreio fantasma"
- Cada quadro precisa passar em 5 testes (confiança, visibilidade, tamanho, salto, cor do alvo).
- Falhou: segura ~0,2 s, depois **para o gimbal** e procura. Nunca anda "no escuro".
- Só retoma se o alvo casar por forma e cor **3 vezes seguidas** no mesmo lugar.
- Rampa de aceleração + filtro + zona morta: sem tranco. Ajuste em *Suave / Equilibrado / Ágil*.

## Novidades da v1.1
- Seleção **ao vivo**: a câmera não congela; você desenha o retângulo sobre a imagem em movimento.
- **Cantoneiras** sobre o alvo durante o rastreio (podem ser desligadas nos ajustes).
  Ficam em magenta e são apagadas (inpaint) de cada quadro antes de rastrear, então não viram alvo fantasma.
- **⚙ Calibrar** (painel flutuante): o app mexe o gimbal um pouco, mede o deslocamento da imagem e descobre
  sozinho pan/tilt, sentido, ganho e latência. Aponte para uma cena com detalhes e segure firme.
- **Enquadramento**: posição do alvo no quadro (centro, terços, espaço de cabeça).
- Segurança: dados velhos (>250 ms) param o gimbal; reconexão automática ao gimbal.

## Créditos
Modelos ViTTrack (OpenCV Zoo, Apache-2.0) e NanoTrack (licença em assets/nanotrack/LICENSE).
