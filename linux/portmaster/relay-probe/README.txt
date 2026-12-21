Relay Probe 0.1.0 - KNULLI / PortMaster-style diagnostic
=======================================================

ES: Extrae el ZIP en la carpeta roms/ports de la tarjeta (SHARE).
    Deben quedar "Relay Probe.sh" y la carpeta "relay-probe" juntos.
    Actualiza la lista de juegos en EmulationStation y ejecuta Relay
    Probe desde Ports. Volvera al menu automaticamente. No requiere
    una cuenta de Telegram ni conexion a Internet.
    En relay-probe/relay-probe-report.txt encontraras el informe.
    Ejecutalo en cada consola y guarda una copia del informe con el
    nombre del dispositivo antes de volver a ejecutar el port.

EN: Extract the ZIP into the roms/ports directory on the SHARE partition.
    Keep "Relay Probe.sh" and the "relay-probe" folder side by side.
    Refresh the EmulationStation game list and launch Relay Probe
    from Ports. It will return to the menu automatically.
    Retrieve relay-probe/relay-probe-report.txt after it finishes.
    The report is overwritten at every run.

If the launcher is not shown, use SSH (optional) to execute:
    sh "/userdata/roms/ports/Relay Probe.sh"

The probe does not modify firmware, open a Telegram session, transmit
information, test Internet connectivity or play media. Hardware access
is limited to read-only inventory and optional capability queries with
timeouts. Review the report before sharing. Only the report is written.
No IP/MAC addresses, Wi-Fi SSIDs, Telegram data or device serial numbers
are intentionally collected.

This is a manually installable diagnostic, not yet a submission to the
official PortMaster catalogue. The presence of drivers or libraries is
not proof that hardware video decoding works.
