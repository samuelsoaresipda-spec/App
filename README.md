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
3. **Iniciar rastreio** → permita captura de **tela inteira** para alinhar seleção e retângulo com a câmera.
4. Na câmera, toque em **◎ Alvo**, toque ou desenhe um retângulo diretamente na câmera ao vivo e grave pelo botão da câmera.
5. O retângulo verde acompanha o alvo; amarelo durante a retenção breve e oculto na busca. O indicador não captura os toques.

## Como evita perder o alvo e o "rastreio fantasma"
- Cada quadro precisa passar em 5 testes (confiança, visibilidade, tamanho, salto, cor do alvo).
- Falhou: segura ~0,2 s, depois **para o gimbal** e procura. Nunca anda "no escuro".
- Só retoma se o alvo casar por forma e cor **3 vezes seguidas** no mesmo lugar.
- Rampa de aceleração + filtro + zona morta: sem tranco. Ajuste em *Suave / Equilibrado / Ágil*.

## Créditos
Modelos ViTTrack (OpenCV Zoo, Apache-2.0) e NanoTrack (licença em assets/nanotrack/LICENSE).
