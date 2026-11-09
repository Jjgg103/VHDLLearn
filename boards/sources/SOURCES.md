# Fuentes de los datos de tarjeta

Cada pin que aparece en `boards/*.yaml` debe citar en `source` uno de estos
archivos (con su línea). Los archivos se guardan **sin modificar**, tal como
se descargaron, para poder comprobar la cita en cualquier momento.

| Archivo | Tarjeta | Origen | Descargado | SHA-256 |
|---|---|---|---|---|
| `pynq-z2/PYNQ-Z2_v1.0.xdc` | PYNQ-Z2 (TUL) | `PYNQ-Z2 v1.0.xdc` dentro de `pynq-z2_v1.0.xdc.zip`, enlazado como *Pynq-Z2 Master XDC constraints* desde la documentación oficial de PYNQ (<https://pynq.readthedocs.io/en/v3.1/overlay_design_methodology/board_settings.html>). Descarga: <https://dpoauwgwqsy2x.cloudfront.net/Download/pynq-z2_v1.0.xdc.zip> (ZIP fechado 2020-08-20). El nombre original tenía un espacio; solo se renombró. | 2026-11-09 | `07441e999bac956c77e78091c782cade278efc5a78affc51e5b12b4800b1fe73` |
| `pynq-z2/board-files-A.0/board.xml` y `part0_pins.xml` | PYNQ-Z2 (TUL) | Board files oficiales de TUL, `pynq-z2/A.0/` dentro de <https://dpoauwgwqsy2x.cloudfront.net/Download/pynq-z2.zip> (ZIP fechado 2018-06-27). Aportan el part (`board.xml`, línea 14), la revisión y un segundo pinout independiente del XDC (`part0_pins.xml`) con el que se cruzan los pines en los tests. | 2026-11-09 | `a565dcb39737d551cbbbb73c0053b973c40bb3dce2274943370d3032c0fea9ae` / `3c809473938e135a925b563b5371c8687ee05c4089376e7318c0c56524cc8a0f` |
| `basys3/Basys-3-Master.xdc` | Basys 3 rev B (Digilent) | <https://raw.githubusercontent.com/Digilent/digilent-xdc/master/Basys-3-Master.xdc> (repositorio `Digilent/digilent-xdc`, licencia MIT) | 2026-11-09 | `f6f289e967f1dab96349a8c7aaee9c7e9db1c0a5346848635ec2f056b922d89c` |

SHA-256 de los ZIP de TUL: `pynq-z2_v1.0.xdc.zip` = `60e6d72e3fd9d8771da60567e038be2e69baf9a95290b627a4955aa89c3048f3`;
`pynq-z2.zip` (board files) = `6fba4c40db5a0c480ca96b2f41719f57e83728a54ac9823578ac21667b2e4e7f`.
De los board files no se guardan `preset.xml` (configuración del PS, exclusiva de Vivado) ni la foto.
El ZIP del XDC incluía también `PYNQ-Z2 v1.0.tcl` (preset del sistema de procesamiento
de Zynq para Vivado). No se guarda porque no describe pines y es exclusivo de
Vivado.

## Notas

- El enlace antiguo `http://www.tul.com.tw/download/pynq-z2_v1.0.xdc.zip`, que
  citan el manual de referencia y versiones viejas de la documentación de PYNQ,
  devuelve 404 desde 2026.
- Estos XDC tienen todas las líneas comentadas: son plantillas *master*. El
  importador lee también las líneas comentadas.
- `pynq_c.xdc` (material del curso, con errores intencionales `<???>`) **no** es
  una fuente de verdad. Solo se usa como caso de prueba del importador.
