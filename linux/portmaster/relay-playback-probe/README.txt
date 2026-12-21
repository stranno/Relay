Relay Playback Probe 0.2.1
========================

Extrae el ZIP en roms/ports/ de la particion SHARE de KNULLI.
Si usas el ZIP hotfix, sobreescribe los dos archivos existentes
y conserva la carpeta samples/ del paquete 0.2.0.
Actualiza la lista de juegos y ejecuta Relay Playback Probe.
Es normal que durante los benchmarks iniciales la pantalla este
negra; no se esta reproduciendo video hasta terminar esas pruebas.
Despues deberian verse cuatro clips de 6 segundos con un tono suave:

  1. H.264 720p30
  2. HEVC 720p30
  3. H.264 1080p30
  4. HEVC 1080p30

El proceso vuelve al menu automaticamente. Cada prueba tiene
un limite de tiempo; si el hardware no admite alguna salida de
video, puede saltarse el clip. Dale hasta 6 minutos para terminar.
Copia relay-playback-probe/relay-playback-report.txt y dinos que
clips viste, si fueron fluidos y si escuchaste el tono.

Este port utiliza las herramientas multimedia que ya trae el
firmware. No instala nada, no modifica ajustes y no usa Internet.
Los clips son patrones sinteticos de prueba generados por FFmpeg.
El informe se sobrescribe cada vez. No es el reproductor final;
ni la enumeracion de aceleradores ni una reproduccion correcta
demuestran por si solas que se uso decodificacion por hardware.

EN: Extract to the KNULLI SHARE roms/ports directory, refresh the
game list and launch Relay Playback Probe. Wait for decode
benchmarks, then watch four brief clips with a quiet tone. Retrieve
relay-playback-probe/relay-playback-report.txt. Each test is
time-bounded. This is a manually installable PortMaster-style test,
not an official catalogue submission.
