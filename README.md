# Lumen Camera

Aplicativo Android nativo de câmera, com interface escura e controles baseados nos recursos reais expostos pelo aparelho.

## Recursos

- Pré-visualização em tempo real com CameraX.
- Foco automático por toque (medição AF/AE).
- Foco assistido por detecção local de rostos com ML Kit; o processamento ocorre no dispositivo.
- Foco manual por distância, quando a lente informa suporte pelo Camera2.
- Ajuste de exposição (EV) dentro do intervalo informado pela câmera.
- Zoom limitado ao intervalo realmente suportado pela câmera ativa.
- Lanterna e flash automático/desativado, quando disponíveis.
- Captura JPEG com qualidade configurada em 98% e salvamento em Pictures/Lumen Camera.
- Alternância entre câmera frontal e traseira.

## Stack

- Kotlin, AndroidX e CameraX 1.6.2.
- ML Kit Face Detection 16.1.7, modelo incluído no aplicativo.
- Android Gradle Plugin 8.7.3, Gradle 8.9 e JDK 17.
- minSdk 23 e compileSdk 35.

## Limitações importantes

O aplicativo não altera a capacidade física do sensor ou da lente. O foco manual depende do suporte do módulo de câmera; detecção de rostos apenas escolhe uma região para o autofocus. O app não promete criar detalhes que não foram capturados. HDR computacional, RAW e modos noturnos específicos do fabricante podem exigir APIs adicionais e não estão simulados nesta versão.

## Compilação

Na aba **Actions**, execute o workflow **Lumen Camera Android Build**. Ele compila a variante debug e publica o APK como artefato `lumen-camera-debug-apk`.
