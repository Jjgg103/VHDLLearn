# VHDLLearn + UFBR

**VHDLLearn** es un entorno gráfico para aprender VHDL: editor, dibujo del
circuito, simulación con GHDL y, desde la rama `ufbr-v0.1`, una ventana para
ver y reconocer las tarjetas FPGA conectadas. Ver `docs/guia_tecnica.pdf`.

**UFBR** (*Universal FPGA Board Recognition*) es su línea de comandos para
llevar un diseño a una tarjeta real. Escribes solo VHDL; UFBR aporta el part,
los pines y las restricciones a partir de una base de tarjetas con fuentes
citadas. La meta es reconocer **cualquier** tarjeta conectada: UFBR no trae cientos
de tarjetas, sino que descarga de internet la que reconoce (catálogo de
[LiteX-boards](https://github.com/litex-hub/litex-boards), 261 tarjetas) y borra
las descargadas que dejan de usarse, salvo las que se marcan para mantener. Es independiente del fabricante: Vivado es un backend opcional (y no se
puede instalar en la máquina de desarrollo); el objetivo es un flujo libre
(GHDL → yosys → nextpnr → openFPGALoader). Ver `docs/ARCHITECTURE.md`.

## Estado (rama `ufbr-v0.1`, 2026-11-17)

| Hito | Qué | Estado |
|---|---|---|
| 0 | Infraestructura, CLI, `ufbr doctor` | ✔ |
| 1 | Modelo de tarjeta, esquema, citas comprobadas, importador XDC, PYNQ-Z2 | ✔ |
| 2 | Entidad superior: rangos y genéricos, validación con GHDL (`ufbr ports`) | ✔ |
| 3 | Mapeo de puertos a pines: convenciones, anotaciones, confianza (`ufbr map`) | ✔ |
| C | Catálogo de internet: importador de LiteX-boards, descarga y limpieza de tarjetas | iniciado |
| R | Reconocimiento en dos pasos: chip por JTAG + tarjeta por USB (apio, openFPGALoader); respuesta graduada; iCE40 por USB; `ufbr synth` | ✔ (2026-11-17, probado con la PYNQ-Z1) |
| 4 | Backends: restricciones, scripts y compilación (`ufbr build [--dry-run]`): openxc7 (libre) y vivado (sin probar) | ✔ |
| 5 | Informes: tiempos de cada reloj, ocupación, errores de GHDL con la línea del VHDL original | ✔ |
| 6 | `detect` (CLI y ventana «Conexiones FPGA»), `program` y `build --program` | ✔ |
| A | «Adaptar»: reescribe el VHDL para la tarjeta reconocida (conexiones, anchos, reloj) con vista previa (`ufbr adapt`) | ✔ (2026-11-17, probado con una Arty Z7-20) |
| 7 | Validación con placas reales | PYNQ-Z1 ✔ (2026-11-12), Arty Z7-20 ✔ (2026-11-17) |

246 tests en verde. Probado con una PYNQ-Z1 real: `detect` la reconoce (2026-11-11) y
`ufbr build ... --program` compila y carga diseños que funcionan en ella (2026-11-12).
El hito R se probó también con la PYNQ-Z1 real (2026-11-17).

## Compilar y ejecutar

```sh
mvn package                                    # compila, ejecuta los tests y genera el jar
java -jar target/VHDLLearn-1.0-SNAPSHOT.jar    # abre la GUI
./ufbr help                                    # CLI de UFBR
```

Requiere Java 25. GHDL es opcional (validación de sintaxis y simulación).
En NetBeans, «Run» necesita la clase principal `com.vhdllearn.App`: está en
`nbactions.xml`, que el `.gitignore` excluye; en otro equipo hay que fijarla en
Propiedades → Run.

### Flujo libre (sin sudo)

Instalado con apio en `~/opt/apio-venv` (oss-cad-suite y openXC7 en
`~/.apio/packages/`). Para usarlo desde la terminal:

```sh
source ~/opt/fpga-libre.sh      # añade las herramientas al FINAL del PATH (no tapa /usr/bin/ghdl)
./ufbr doctor                   # todo ✔ salvo las suites de fabricante
```

La receta para compilar a mano un bitstream de la PYNQ-Z2 está en
`docs/ufbr_guia_tecnica.pdf` (Recetas).

## Uso de UFBR

```sh
./ufbr doctor                                  # herramientas instaladas, por función
./ufbr boards                                  # tarjetas conocidas
./ufbr boards show pynq-z2                     # FPGA, relojes, recursos y confianza de cada dato
./ufbr boards check                            # esquema, reglas y que cada cita sea real
./ufbr import tarjeta.xdc --id mi-tarjeta -o boards/mi-tarjeta.yaml   # borrador desde un XDC master
./ufbr ports top.vhd [--no-ghdl]               # entidad superior: puertos con dirección y ancho
./ufbr map top.vhd --board pynq-z2 [--allow-unverified]   # a qué pin va cada bit
./ufbr adapt top.vhd --board digilent-arty-z7-20 [-o otro.vhd | --write]
                                               # reescribe el VHDL para la tarjeta (sin -o ni
                                               # --write solo muestra los cambios)
./ufbr detect [--all]                          # USB conectados; marca los adaptadores JTAG
                                               # y qué tarjeta parece cada uno por USB
./ufbr detect --busdev 3:7 --cable digilent    # chip por JTAG + tarjeta por USB: «es esta»,
                                               # «es una de estas» o «solo sé el chip»
./ufbr detect --busdev 3:7 --cable digilent --remember digilent-pynq-z1   # y la recuerda
./ufbr detect --busdev 3:7 --forget            # olvida el adaptador
                                               # (si no está instalada, la busca en internet)
./ufbr synth top.vhd --part xc7z020            # sin tarjeta: síntesis y celdas, sin bitstream
```

Tarjetas de internet (se guardan en `~/.local/share/ufbr/`, o en `$UFBR_DATA`):

```sh
./ufbr boards search basys        # busca en el catálogo (lo descarga la primera vez, ≈1,3 MB)
./ufbr boards install digilent-basys3   # la instala y la mantiene
./ufbr boards keep|unkeep <id>    # mantener o dejar que UFBR la borre cuando no se use
./ufbr boards prune               # borra ya las descargadas que no se mantienen
./ufbr boards remove <id>         # desinstala una
./ufbr boards update              # vuelve a descargar el catálogo
./ufbr import plataforma.py --id x -o x.yaml   # borrador desde una plataforma de LiteX
```

Regla: lo que instalas tú se mantiene; lo que UFBR descarga solo (al reconocer
una tarjeta con `detect` o al nombrarla con `map`, `build` o `program`) se borra
cuando usas otra, **salvo si está recordada para un adaptador** (la tarjeta que
tienes conectada no se borra). `--offline` evita conectarse.

Mapeo: por nombre (`clk`, `led`, `sw`, `btn`, `led0`, `led4_r`...) o con
anotaciones en el VHDL:

```vhdl
-- ufbr: port=leds resource=led
rojo : out std_logic;   -- ufbr: resource=led4.r
```

Compilar (por defecto en `<carpeta del VHDL>/build/<tarjeta>/`):

```sh
./ufbr build top.vhd --board digilent-pynq-z1 --dry-run   # qué archivos y órdenes, sin hacer nada
./ufbr build top.vhd --board digilent-pynq-z1             # hasta top.bit (≈5 s un diseño pequeño),
                                                          # con tiempos y ocupación; falla si un reloj
                                                          # no cumple (--allow-timing-fail lo acepta)
./ufbr build top.vhd -b pynq-z2 --backend vivado -o out/  # otro backend u otro directorio
```

Las herramientas se buscan en el `PATH` y, si no están, en los paquetes de apio
(`~/.apio/packages/{oss-cad-suite,openxc7}/bin`): no hace falta `source`.

Cargar en la tarjeta (SRAM: se borra al apagarla):

```sh
./ufbr build top.vhd --board digilent-pynq-z1 --program        # compilar y cargar
./ufbr program build/digilent-pynq-z1/top.bit -b digilent-pynq-z1 [--dry-run]
```

Antes de cargar, UFBR comprueba que el part del bitstream sea el de la tarjeta, usa
el adaptador recordado para ella (o el único conectado, o `--busdev`/`--cable`),
y lee la cadena JTAG para encontrar el chip y su posición. Después comprueba DONE.

## GUI: ventana «Conexiones FPGA»

Botón **FPGA**, menú **FPGA → Conexiones FPGA...** o **F8**. Lista los USB:
**verde** = tarjeta reconocida y confirmada; **ámbar** = adaptador JTAG (puede ser
una FPGA). Seleccionar → elegir el cable → **Reconocer** (lee los IDCODE con
openFPGALoader y compara el USB con la tabla de apio; da «es esta tarjeta», «es una
de estas» o «solo sé el chip», con las razones) → elegir la tarjeta (la lista va de
más a menos probable) → **Recordar** (se guarda en `~/.config/ufbr/probes.json`).
Sin chip (iCE40) reconoce solo por USB. Si en internet hay tarjetas con ese chip que no
están instaladas, aparecen también («se descargará de internet») y se instalan al
recordarlas. El botón **Tarjetas instaladas...** abre una ventana para marcar las
que se mantienen, desinstalar, borrar las no marcadas y buscar y añadir tarjetas
del catálogo.

Con una tarjeta recordada (verde) seleccionada, **Cargar ▾** compila y carga en ella el
VHDL abierto en el editor, o carga un `.bit` ya hecho. Hace lo mismo que
`ufbr build ... --program` y `ufbr program`, con las mismas comprobaciones, y muestra
su salida en la ventana.

Para probarla sin placa: `-Dufbr.usb.sysfs=<dir>`, `-Dufbr.usb.devroot=<dir>` y
`-DopenFPGALoader.path=<script>` (ver `docs/ARCHITECTURE.md`).

## Ejemplos

- `ejemplos/siete_segmentos/`: display de 7 segmentos de dos dígitos multiplexado,
  con banco de pruebas; en la PYNQ-Z1 se ve en los LED. Probado en la placa.

## Seguridad del hardware

Un pin o un estándar de E/S equivocado puede dañar la tarjeta. Por eso UFBR solo
construye o programa con datos `verified` o `documented`, y cada dato documentado
cita el archivo y la línea de donde sale. `ufbr boards check` comprueba que esas
líneas contengan de verdad ese pin. El mapeo rechaza una salida sobre un recurso
de entrada y dos puertos sobre el mismo pin; nunca elige entre varias tarjetas,
relojes o cables candidatos: pregunta.

## Próxima sesión

Lista completa: **`docs/PENDIENTE.md`**. Contexto: `docs/ufbr_guia_tecnica.pdf` e
`docs/ufbr_informe_tecnico.pdf`.

```sh
cd ~/VHDL_learn/VHDLLearn
git switch ufbr-v0.1 && git pull
mvn package                         # 246 tests (7 se omiten sin boards/sources/descargar_tul.sh)
source ~/opt/fpga-libre.sh && ./ufbr doctor
```

1. **Con una placa** (lo primero si hay acceso a una):
   - instalar una vez la regla udev de openFPGALoader (comando en `docs/PENDIENTE.md`);
   - GUI → F8 → elegir el cable → Reconocer, y comprobar que la salida real de
     `--detect` coincide con la esperada (`HwTest.DETECT_ZYNQ`, sacada del código
     fuente de openFPGALoader v1.1.1);
   - cargar a mano un blinky compilado con el flujo libre.
2. **Decisiones pendientes**: ¿la dirección deducida del encabezado del XDC
   (`##LEDs` → salida) sigue `documented` o pasa a `inferred`? (decide si LEDs y
   botones exigen `--allow-unverified`). ¿Hay una placa iCE40/ECP5 para el flujo
   100 % libre?
3. **Hito 4**: interfaz `Backend`; backend libre para serie 7 (`yosys -m ghdl` →
   nextpnr-xilinx → `fasm2frames` → `xc7frames2bit`) que escriba el XDC desde
   `Mapping` (con `create_clock` por reloj) y `--dry-run`; luego el de Vivado
   (Tcl non-project, sin poder ejecutarlo aquí). Ojo: usar `yosys -m ghdl`, no
   `ghdl --synth --out=verilog`, que convierte `std_logic_vector(0 downto 0)` en escalar.
4. Después: `program` (hito 6), lectura de informes (hito 5), Basys 3 (hito 7).

## Licencia

[MIT](LICENSE) © 2026 Juan José García Gil. Los componentes y datos de terceros conservan su propia licencia: ver [`AVISOS_TERCEROS.md`](AVISOS_TERCEROS.md).
