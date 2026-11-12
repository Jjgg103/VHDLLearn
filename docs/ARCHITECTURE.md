# UFBR — arquitectura

UFBR (*Universal FPGA Board Recognition*) convierte "un archivo VHDL + el nombre
de una tarjeta" en una FPGA programada, sin proyectos, sin elegir el part y sin
escribir archivos de restricciones.

Es un proyecto **independiente del fabricante**. Vivado, Quartus o Gowin son
backends opcionales; el objetivo a largo plazo es un flujo completamente libre
(GHDL → yosys → nextpnr → generador de bitstream → openFPGALoader).

> Estado (2026-11-12): hitos 0 a 6 (modelo, citas, parser, mapeo, compilación, informes, programación),
> catálogo de LiteX-boards y `detect`. Las secciones marcadas *(pendiente)* se
> completan en los hitos siguientes.

## Módulos

Todo vive en `com.vhdllearn.ufbr`, dentro del repositorio de VHDLLearn, pero
**sin depender de la GUI**: `ArchitectureTest` falla si algo de `ufbr` importa
`ui`, `editor`, `circuit`, Swing o AWT. Solo puede usar `vhdl` (parser), `ghdl`
(GHDL) y `util`. Así se puede separar en su propio repositorio cuando convenga.

| Paquete | Qué hace |
|---|---|
| `ufbr.model` | Modelo neutral: `Board`, `Fpga`, `Clock`, `Resource`, `PinSpec`, `Fact<T>`, `Confidence` |
| `ufbr.board` | Carga y validación: `BoardLoader` (YAML → esquema → reglas → citas), `BoardSchema`, `BoardValidator`, `SourceCitations`, `BoardRepository` |
| `ufbr.importer` | `Importer` (interfaz), `XdcImporter`, stubs `PendingImporter` (PDF, board files de Vivado) |
| `ufbr.litex` | `Py` (lector de un subconjunto de Python, sin ejecutar nada), `LitexImporter` (plataforma de LiteX-boards → `Board`), `PartSplit` (part → dispositivo, encapsulado, velocidad) |
| `ufbr.store` | `Fetcher` (HTTPS con el cliente de Java), `LitexCatalog` (índice de LiteX-boards), `BoardStore` (tarjetas descargadas, «mantener», limpieza), `BoardService` (fachada para el CLI y la GUI) |
| `ufbr.tools` | Catálogo neutral de herramientas externas, inventario (`ufbr doctor`) y `ToolLocator` (PATH + paquetes de apio) |
| `ufbr.hdl` | `HdlAnalyzer` (VHDL → `TopLevel`: entidad superior, genéricos y puertos con dirección y ancho; valida con GHDL si está) |
| `ufbr.mapping` | `Annotation` (comentarios `-- ufbr:`), `Mapper` (convenciones, reglas de dirección, confianza y pines compartidos) y `Mapping` (un `Assignment` por bit) |
| `ufbr.cli` | `UfbrCli` y subcomandos (`boards`, `import`, `ports`, `map`, `build`, `program`, `detect`, `doctor`); `DesignLoader` es lo común a `map`, `build` y `program`; `Programmer`, la carga; `Hardware`, el acceso a USB/openFPGALoader/adaptadores (falso en los tests) |
| `util` | `Executables` (buscar programas) y `ProcessRunner` (ejecutar con tiempo límite); los comparte `ghdl.GhdlRunner` |
| `ufbr.hw` | `UsbScanner` (lee `/sys/bus/usb/devices`, sin permisos), `OpenFpgaLoader` (catálogos `--list-cables`/`--list-fpga` y `--detect`), `BoardRecognizer` (chip → tarjetas candidatas), `KnownProbes` (`~/.config/ufbr/probes.json`; lo escriben «Recordar esta tarjeta» y `detect --remember <id>`, que solo acepta una tarjeta candidata para el chip leído; `detect --forget` lo borra) |
| `ufbr.backend` | `Backend` (interfaz), `BuildPlan` (archivos + pasos), `BuildRunner` (escribe y ejecuta), `XdcWriter`, `OpenXc7Backend` + `OpenXc7Package`, `VivadoBackend`, `Backends` (elección) |

## Modelo de datos

Un YAML por tarjeta en `boards/<id>.yaml`, validado con
`src/main/resources/ufbr/board.schema.json` (JSON Schema 2020-12).

```yaml
schema_version: 1
id: pynq-z2                       # valor de --board
board:   {name, manufacturer, revision}                    # cada uno es un Fact
fpga:    {vendor, family, device, package, speed_grade, part}
clocks:
  - id: sysclk
    frequency_hz: {value: 125000000, confidence: documented, source: "sources/...xdc:9"}
    pin: {pin: H16, iostandard: LVCMOS33, confidence: documented, source: "sources/...xdc:8"}
resources:
  - id: led
    kind: led                     # led, rgb_led, button, switch, seven_segment, uart, pmod, gpio, ...
    direction:    {value: output, confidence: documented, source: "sources/...xdc:25"}
    active_level: {confidence: unknown, source: el XDC no lo indica}
    pull:         {confidence: unknown, source: el XDC no lo indica}
    pins:
      - {index: 0, pin: R14, iostandard: LVCMOS33, confidence: documented, source: "sources/...xdc:27"}
sources:
  - {file: sources/pynq-z2/PYNQ-Z2_v1.0.xdc, url: ..., sha256: ...}
```

- **`Fact<T>`**: valor + `confidence` + `source`. Un dato `unknown` no lleva valor.
  Un dato `verified`, `documented` o `inferred` lleva valor y `source`.
- **`PinSpec`**: pin del encapsulado y estándar eléctrico. Van juntos porque
  siempre salen de la misma línea; su `confidence` cubre a los dos.
- **Recursos**: vectoriales (pines con `index`; el bit *i* del puerto va al pin
  con `index: i`), compuestos (pines con `signal`, p. ej. `r/g/b`) o de un bit.
- **Neutralidad**: no hay ningún concepto de Vivado en el modelo. `part` es el
  identificador del fabricante del chip; cada backend lo traduce. Los
  estándares (`LVCMOS33`, `TMDS_33`) se guardan tal como los escribe el
  documento; cada backend los valida para su herramienta.

### Confianza

| Valor | Significa | ¿Construir/programar? |
|---|---|---|
| `verified` | Comprobado en la tarjeta real | sí |
| `documented` | Literal en un documento citado como `archivo:línea` | sí |
| `inferred` | Deducido; `source` explica cómo | solo con `--allow-unverified` |
| `unknown` | No se sabe | solo con `--allow-unverified` |

La regla bloquea los datos que llegan al hardware o a las restricciones: `part`,
pin y estándar de cada puerto usado, dirección del recurso y frecuencia de los
relojes usados. Polaridad, pull, familia y nombres son informativos: se
muestran con su confianza pero no bloquean, porque en v0.1 no se genera nada a
partir de ellos.

### Comprobación de citas (`SourceCitations`)

`ufbr boards check` (y los tests) comprueban que:

1. cada archivo de `sources` existe y su SHA-256 coincide con el guardado;
2. cada `source` con forma `archivo:línea[,línea]` cita un archivo declarado y
   una línea que existe;
3. la línea citada de un pin confiable contiene **ese pin y ese estándar** como
   palabras completas;
4. la línea citada de una frecuencia contiene un `-period` que la respalda
   (con un 0,01 % de tolerancia) o un `frequency value="..."`;
5. la línea citada de un dato textual (`part`, `vendor`...) contiene el valor.

Un pin escrito de memoria, o copiado mal, no pasa el punto 3.

### Fuentes contradictorias

Si dos documentos oficiales dicen cosas distintas de un mismo pin, ese pin se
marca `unknown` y `source` cita las dos líneas. En PYNQ-Z2 pasa con los 8 pines
de HDMI Tx: el XDC dice `TMDS_33` y `part0_pins.xml` dice `LVCMOS33`
(`PynqZ2BoardTest` lo vigila).

## Entidad superior (`ufbr.hdl`)

`HdlAnalyzer.analyze(código, "top.vhd")` hace tres pasos:

1. **Analizador propio** (`vhdl.VhdlParser`, el mismo de la GUI): extrae la
   entidad, los genéricos con su valor por defecto y cada puerto con su tipo y
   su `Design.Range` (`left`, `right`, `downto`/`to`; `msb == left`). Los
   límites los calcula `vhdl.ConstEval`: enteros con base (`16#FF#`), `+ - * /
   mod rem ** abs` con la precedencia de VHDL (`-7 mod 3 == -1`), genéricos y
   constantes enteras ya calculados, y `x'length/'high/'low/'left/'right`,
   `x'range/'reverse_range` de señales (no de otros puertos: VHDL no lo
   permite en la lista de puertos). Lo que no puede calcular (constantes de un
   paquete, funciones) **no lo adivina**: lo anota en `Decl.rangeProblem`.
2. **GHDL** (`ghdl -s --std=08 -fsynopsys`), si está instalado: es quien
   decide si el código es VHDL correcto; sus errores salen con
   `archivo:línea:columna`.
3. **Reglas de UFBR**: solo `std_logic`, `std_ulogic`, `bit` y sus vectores
   (`*_vector`, `signed`, `unsigned`) se llevan a pines; cada vector necesita un
   ancho fijo y no nulo.

Los errores del analizador propio dentro de la entidad cuentan siempre; los
del resto del archivo (que el analizador no entiende todo VHDL) solo como
avisos y solo si no hay GHDL.

Compatibilidad con la GUI: `Decl` conserva su constructor y su `bus`; los
problemas de rango y de genéricos van a `Decl.rangeProblem`,
`Generic.problem` y `Design.notes`, nunca a `Design.messages`, así que la GUI
muestra exactamente lo mismo que antes del hito 2.

`TopLevel.Port.bits()` da el nombre de cada bit de MSB a LSB (`led[3]` …
`led[0]`; un `std_logic_vector(0 downto 0)` es `led[0]`, no `led`). Es la forma
de XDC, PCF y LPF, y la que produce `yosys -m ghdl`; ojo, `ghdl --synth
--out=verilog` en cambio convierte el vector de 1 bit en escalar.

`ufbr ports <top.vhd> [--no-ghdl]` muestra el resultado.

## Mapeo (`ufbr.mapping`)

`Mapper.map(top, board, anotaciones, "top.vhd", options)` decide el pin de cada
bit. **Mandan las anotaciones**:

```vhdl
-- ufbr: port=leds resource=led          -- puerto entero a un recurso
-- ufbr: port=rgb(2) resource=led5.r     -- un bit a una señal de un recurso compuesto
rojo : out std_logic;  -- ufbr: resource=led4.r   (sin port=: el puerto de esa línea)
```

`resource` puede ser `id` (recurso o reloj), `id[i]` o `id.señal`. **No existe
`pin=`**: los pines solo salen de la tarjeta, citada y comprobada.

Sin anotación, por convención y en este orden:

1. nombre igual a un reloj o recurso (`sysclk`, `led`, `sw`, `btn`, `ja`);
2. `clk`, `clock`, `sys_clk`, `clk_i`... si la tarjeta tiene **un solo** reloj;
3. `leds`, `switches`, `buttons`... si hay **un solo** recurso de ese `kind`;
4. `led0`/`led_0` → `led[0]` (solo `led`, `switch`, `button`: en un Pmod, `ja1`
   sería ambiguo con la numeración física JA1..JA10);
5. `led4_r` → `led4.r` en un recurso compuesto.

Si hay varios candidatos no se elige: es un error que pide anotar.

Reglas:

- **Índices**: el bit *i* del puerto va al pin con `index: i` (`led(0 to 1)` usa
  `led[0]` y `led[1]`; `led(7 downto 4)` es un error en una tarjeta con 4 LEDs).
  Usar menos pines que el recurso se acepta con una nota.
- **Dirección**: `out` sobre un recurso `input` (un botón) es **error**, porque
  la FPGA forzaría un pin que ya maneja la tarjeta; `in` sobre un `output` es
  un aviso; `inout` exige `inout`. Un reloj solo admite `in`.
- **Confianza** (la regla de la sección anterior): pin, estándar, dirección del
  recurso y frecuencia del reloj tienen que ser `verified` o `documented`. Si
  no, es error; con `--allow-unverified` pasa a aviso, `Mapping.unverified()`
  queda en `true` y `ufbr map` lo anuncia con un «⚠ ATENCIÓN». Un pin sin
  nombre o sin estándar no se usa nunca.
- **Pines compartidos**: dos bits sobre el mismo pin físico es error (en PYNQ-Z2,
  `ja[0]` y `rpio_04_r` son el mismo pin).

`ufbr map <top.vhd> --board <id> [--allow-unverified] [--no-ghdl]` imprime la
tabla (bit, dirección, recurso, pin, estándar, confianza, origen) y los relojes
usados con su frecuencia. Si hay errores no imprime la tabla, para no mostrar
como válida una conexión que no lo es.

## Detección (`ufbr.hw`)

La usan `ufbr detect` y la ventana **FPGA → Conexiones FPGA** (F8, o el botón «FPGA»)
de la GUI.

- **USB**: `UsbScanner` lee `/sys/bus/usb/devices` (VID:PID, fabricante, producto,
  serie, bus:dispositivo). No abre nada.
- **Adaptador JTAG**: un VID:PID que coincide con un cable de
  `openFPGALoader --list-cables`. El mismo FT2232 (`0403:6010`) lo usan 15 cables, así
  que el cable **no se elige solo**: la GUI pone primero los que aparecen en el nombre
  del dispositivo («digilent» en «Digilent Adept USB Device») pero el usuario elige,
  porque el cable decide qué patillas mueve el adaptador.
- **Reconocer**: `openFPGALoader -c <cable> --busdev-num B:D --detect` solo lee los
  IDCODE. Antes se comprueba que `/dev/bus/usb/BBB/DDD` sea escribible; si no, se
  explica cómo instalar la regla udev oficial (`99-openfpgaloader.rules` de v1.1.1).
- **Tarjeta**: `BoardRecognizer` busca en la base las tarjetas cuyo `fpga.device`
  coincide con el modelo leído. JTAG identifica el chip, no la tarjeta: con varias
  candidatas decide el usuario. Un ARM Cortex-A9 en la cadena es el procesador de la Zynq.
- **Conocida (verde)**: solo cuando el usuario confirma la tarjeta; se guarda en
  `~/.config/ufbr/probes.json` con la clave `VID:PID#serie` (o `VID:PID@puerto` si el
  adaptador no tiene serie).

Los formatos de salida son los de openFPGALoader v1.1.1 (`src/main.cpp`, líneas
406-427); las listas de las pruebas son capturas reales. `--detect` no se ha probado
con una placa: su formato sale del código fuente. Para probar sin placa:
`-Dufbr.usb.sysfs=...`, `-Dufbr.usb.devroot=...` y `-DopenFPGALoader.path=...`.

## Importadores

```java
public interface Importer {
    String id();
    String description();
    boolean accepts(Path file);
    default boolean available() { return true; }
    Result importFrom(Request request) throws IOException;   // → Board + avisos
}
```

Un importador produce un **borrador** del mismo `Board`. Lo que el documento no
dice queda `unknown`. Una persona lo revisa, completa `board` y `fpga` con sus
fuentes y lo guarda en `boards/`. Un importador nuevo (PDF, board files de
Vivado, LiteX) no necesita cambiar el modelo: solo tiene que poner `confidence`
y `source` a cada dato que extraiga.

`XdcImporter` lee XDC master estilo Digilent/TUL, con líneas comentadas o no y
en formato `-dict {...}` o de una propiedad por línea:

- **Clase del recurso:** sale del encabezado de sección (`## LEDs`,
  `##Buttons`...). La dirección se deduce de la clase (LED → salida, botón y
  switch → entrada, Pmod y GPIO → inout) y cita la línea del encabezado. Las
  demás clases quedan con dirección `unknown`.
- **Marcas `<???>`:** cada una deja el dato `unknown` y genera un aviso con su
  línea. Un puerto `<???>` es un error, porque no se sabe a qué recurso
  pertenece.
- **Comentarios:** los de cada línea (`#IO_L.. Sch=..`) **no** se usan. Hay
  archivos oficiales en los que están mal.
- **Choques de nombres:** un escalar con el mismo nombre que un vector se
  renombra a `<id>_scalar`.

### `LitexImporter`

Lee `litex_boards/platforms/*.py` con `Py`, que construye un árbol de valores
(cadenas, números, listas, tuplas, diccionarios, llamadas, nombres) y deja como
`Opaque` lo que no entiende (comprensiones, condicionales). No ejecuta Python.

- **Part:** primer argumento de `XxxPlatform.__init__(self, part, _io, _connectors)`.
  Si es literal, `documented` con esa línea; si se calcula (`device + "-6BG381C"`,
  `{...}[variant]`, f-strings), `inferred` citando las líneas usadas.
- **Variantes:** un parámetro del `__init__` que cambia el part (por
  `assert device in [...]` o por `{...}[variant]`) da una tarjeta por valor
  (`digilent-arty-a7-35`, `digilent-arty-a7-100`).
- **Pines:** cada `("user_led", 0, Pins("R14"), IOStandard("LVCMOS33"))` es un
  pin `documented` que cita las líneas del pin y del estándar; los de conector
  (`Pins("pmoda:0")`) citan además la línea del conector. Un pin con dos
  estándares distintos en el archivo queda `unknown` en todos sus usos.
- **Recursos:** se agrupan por nombre (`user_led` 0..n → vector; `Subsignal` →
  señales). La clase sale del nombre (`user_led` → LED, `user_btn` → botón,
  `serial` → UART...) y la dirección, de la clase. `Inverted()` da activo a
  nivel bajo `documented`; el sufijo `_n`, `inferred`.
- **Relojes:** `default_clk_name`/`default_clk_period` y `add_period_constraint`
  (`documented`); si no, la frecuencia del nombre (`clk25` → 25 MHz, `inferred`).

## Catálogo de tarjetas de internet (`ufbr.store`)

```
LitexCatalog.download   1 petición: zip de master (≈1,3 MB); el commit va en el comentario del zip
        │               importa y valida en memoria cada plataforma (y variante)
        ▼
~/.local/share/ufbr/catalog/litex-boards.json   índice (≈130 KB): id, archivo, SHA-256, part, recursos
        │
BoardService.install(id)   descarga solo ese archivo del mismo commit, comprueba el SHA-256,
        │                  importa, valida esquema + reglas + citas y escribe
        ▼
~/.local/share/ufbr/boards/<id>.yaml + boards/sources/<id>/<archivo>.py + installed.json
```

`BoardRepository.standard()` es la base incluida en el jar más ese directorio
(gana la incluida si un id está en las dos). `BoardService.remoteCandidates`
busca en el índice los chips de la cadena JTAG (por prefijo, igual que
`BoardRecognizer`) y, si no encuentra nada y el índice tiene más de 7 días, lo
vuelve a descargar.

**Limpieza.** Cada tarjeta instalada lleva `keep`. Las que instala el usuario
(`boards install`, «Instalar y mantener») llevan `keep = true`; las que descarga
UFBR al reconocer o mapear, `false`. `BoardService.use(id)` apunta el uso y
borra las demás sin `keep` (`BoardStore.prune`), **salvo las recordadas para un
adaptador** (`KnownProbes.boards()`, leído en cada limpieza: si se olvida el
adaptador, su tarjeta vuelve a poder borrarse). Lo llaman «Recordar esta tarjeta»,
`detect` (cuando descarga), `map`, `build` y `program`. `boards prune` y «Borrar
las no marcadas» usan `BoardService.prune()`, con la misma excepción;
`boards remove` sí la borra, avisando.

**Red.** `Fetcher` es la única puerta a internet: `GET` con un `User-Agent`
genérico, un reintento ante cortes y mensajes en castellano. `Fetcher.offline()`
(`--offline`) y los tests (`BoardServiceTest.FakeNet`) no se conectan; Maven
apunta `ufbr.data` a `target/ufbr-test-data`.

## Cómo agregar una tarjeta

**Si está en LiteX-boards**, no hace falta: `ufbr boards install <id>`. Para
llevarla a la base incluida, `ufbr import <plataforma>.py --id <id> --as
sources/<id>/<plataforma>.py --url <url> -o boards/<id>.yaml` y seguir desde el
paso 3. Si no está:

1. Descarga los documentos oficiales a `boards/sources/<id>/`, sin
   modificarlos. Anota la URL, la fecha y el SHA-256 en `boards/sources/SOURCES.md`.
2. Importa el XDC master:
   `ufbr import boards/sources/<id>/<archivo>.xdc --id <id> --as sources/<id>/<archivo>.xdc --url <url> -o boards/<id>.yaml`
3. Completa `board` y `fpga` citando `archivo:línea` del documento que los
   contiene (board files, manual). Si algo no está documentado, déjalo
   `unknown` o `inferred` con la explicación.
4. Añade a `sources` cada documento citado, con su `sha256`.
5. Si hay un segundo documento independiente, crúzalo (ver `PynqZ2BoardTest`)
   y marca `unknown` lo que se contradiga.
6. `ufbr boards check <id>` tiene que dar 0 errores. Añade un test como
   `PynqZ2BoardTest`, con su golden contra el importador.

## Compilación (`ufbr.backend`)

`ufbr build` = `DesignLoader` (VHDL → tarjeta → `TopLevel` → `Mapping`, igual que
`map`) + un `Backend` que **planifica** + `BuildRunner` que **ejecuta**.

- **`BuildPlan`**: archivos a escribir (rutas relativas al directorio de
  compilación) y pasos (programa, argumentos, log, tiempo máximo), más los
  problemas. `--dry-run` imprime el plan y el contenido de los archivos
  generados, sin escribir nada. Los problemas de entorno (falta un programa o la
  chipdb) van en el plan: el plan se enseña igual, con los nombres a secas.
- **`BuildRunner`**: crea el directorio, borra el bitstream anterior, escribe los
  archivos y ejecuta los pasos en ese directorio; la salida de cada paso va
  entera a su log. Se para en el primero que falla y el CLI enseña las últimas 15
  líneas.
- **Elección** (`Backends`): `--backend <id>`, o el primero que sirve para la
  tarjeta y tiene sus programas; si ninguno los tiene, el primero que sirve. Los
  libres van primero.
- **Nombres**: el VHDL se copia a `src/` con un nombre sin espacios
  (`Sources.safeName`), porque los scripts de yosys no admiten comillas. La
  entidad y los puertos se usan tal como están declarados: el plugin de GHDL para
  yosys conserva las mayúsculas (`Top`, `LED[0]`).

### Informes (hito 5)

Tras una compilación que termina bien, `Backend.report` devuelve un
`BuildReport`: un `ClockTiming` por reloj (frecuencia alcanzada y, si UFBR le
puso `create_clock`, la pedida), la ocupación (`Usage`) y los avisos de los
logs. El CLI decide qué es grave:

- Un reloj de la tarjeta que **no cumple** tiempos es un **error**: el bitstream
  queda, pero `build` sale con código 1, salvo con `--allow-timing-fail`.
  nextpnr-xilinx termina con 0 aunque no cumpla, así que la comprobación es de UFBR.
- Un reloj **sin restricción** (sale de la lógica: un contador usado como reloj)
  es un **aviso** que explica la alternativa (un reloj + habilitación). nextpnr lo
  compara con 12 MHz por defecto; UFBR no lo juzga.
- `LogDiagnostics` saca de los logs los mensajes de GHDL sobre la copia de
  `src/` y los traduce a la ruta original (`BuildPlan.sourceCopies`), y las líneas
  `ERROR:` de yosys y nextpnr. Si un paso falla y no hay ninguna, el CLI enseña
  el final del log.
- `Backend.knownIssues` reconoce fallos conocidos de las herramientas, para
  decir que no son culpa del diseño.

El backend por defecto no lee informes y el CLI lo dice («no se han comprobado
los tiempos»): la ausencia de datos nunca se presenta como éxito.

### `openxc7` (serie 7 de Xilinx, libre)

`yosys -m ghdl -s synth.ys` (`ghdl --std=08`, `synth_xilinx -flatten -abc9 -arch
xc7`) → `nextpnr-xilinx --chipdb --xdc --json --fasm --report report.json` →
`fasm2frames --part --db-root` → `xc7frames2bit`. El part se compone con
`device` + `package` + `speed_grade` (`XilinxPart`), no con `part`, porque LiteX
lo escribe con guiones (`xc7z020-clg400-1`). `OpenXc7Package` lee
`XILINX-PARTS-INDEX.json` del paquete de apio: directorio de Project X-Ray de
cada part, qué chipdb necesita y si la release la publica; si falta, el error
da la URL de descarga. Comprobado con una PYNQ-Z1: el bitstream es idéntico,
salvo la fecha de la cabecera, al que se cargó a mano y funcionó.

`NextpnrReport` lee `report.json` (`fmax`, `utilization`; mismo formato en todas
las arquitecturas de nextpnr). Un reloj restringido sale como `"(internal) clk"`.
De la serie 7 se muestran LUT (`SLICE_LUTX` cuenta posiciones LUT5/LUT6: el total
es el doble de las LUT del catálogo), biestables, CARRY4, BRAM, DSP48E1, BUFG y
pines (`PAD`, sin total: incluye pines que la lógica no puede usar).

**Fallo de openXC7 2026-09-24:** `fasm2frames` aplica reglas empíricas que
recorren un `set` de Python; con dos candidatas, la elegida dependía de la
semilla de hash y el mismo FASM daba unas veces bitstream y otras
`KeyError: 'INT_L_X62Y156'` (una baldosa fuera del chip). UFBR fija
`PYTHONHASHSEED=0` en ese paso (resultado reproducible) y, si aun así falla,
explica que es de la herramienta.

### `vivado` (opcional, sin probar)

Tcl de modo no proyecto: `read_vhdl -vhdl2008`, `read_xdc`, `synth_design`,
`opt_design`, `place_design`, `route_design`, informes y `write_bitstream`. No
se ha ejecutado nunca (no hay Vivado en la máquina de desarrollo); el plan lo dice.

## Programación (`ufbr program`, `build --program`)

`Programmer` carga con `openFPGALoader -c <cable> --busdev-num <b:d> --index-chain <i>
<bit>`, siempre en SRAM (volátil; no toca la flash). Antes, en este orden:

1. **Bitstream**: si es un `.bit` de Xilinx, `XilinxBitstream` lee su cabecera y el
   part tiene que empezar por dispositivo + encapsulado de la tarjeta (otro
   encapsulado cambia los pines). Vivado escribe a veces el part sin `xc`.
2. **Adaptador**: `--busdev`; si no, el recordado para esa tarjeta en
   `KnownProbes`; si no, el único adaptador JTAG conectado, **salvo que esté
   recordado como otra tarjeta**: PYNQ-Z1 y PYNQ-Z2 llevan el mismo xc7z020 y la
   cadena JTAG no las distingue, pero los pines no son los mismos.
3. **Cable**: `--cable`, el recordado o el único que encaja con el VID:PID. Un
   FT2232 encaja con muchos: entonces hay que elegirlo o reconocer la tarjeta antes.
4. **Cadena JTAG** (`--detect`): tiene que contener el chip de la tarjeta; su
   posición es el `--index-chain` (en Zynq, 1: el 0 es el ARM).

Después se lee `done 1`/`done 0` de la salida de openFPGALoader (serie 7). DONE
bajo es un fallo; sin dato, se dice que no se comprobó. `build --program` solo
carga si la compilación terminó bien (tiempos incluidos, salvo `--allow-timing-fail`).

En la GUI, el botón «Cargar» de «Conexiones FPGA» ejecuta el CLI en el mismo proceso
(`new UfbrCli(...).run(...)` en un `SwingWorker`) con `--busdev` del adaptador
seleccionado, y muestra la salida con `LineSink`: la GUI no repite ninguna comprobación.

## Cómo agregar un backend

1. Implementa `Backend` en `ufbr.backend`: `id()`, `description()`,
   `unsupported(Board)` (el motivo, o vacío), `requiredTools()` y `plan(...)`.
2. En `plan`, genera las restricciones en el formato de la herramienta a partir
   de `request.mapping()`: un pin y estándar por `Assignment`, un reloj por cada
   `Assignment` con `clock()`. Para XDC ya está `XdcWriter`; para PCF, LPF o CST,
   escribe un `XxxWriter` análogo, con la cita de cada pin en un comentario.
3. Copia el VHDL con `Sources.safeName` y usa rutas relativas al directorio de
   compilación. Resuelve cada programa con el localizador recibido; si falta,
   añade un error al plan y deja su nombre a secas.
4. Pon los errores de entorno y las limitaciones en `problems` (error, aviso o nota).
5. Regístralo en `Backends.standard`, después de los libres si es de fabricante.
6. Añade un test como `BackendTest.openxc7PlanCompleto`, con herramientas falsas
   (`/fake/bin/...`) y, si hace falta, un paquete falso en un `@TempDir`.
