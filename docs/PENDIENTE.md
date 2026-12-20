# UFBR: pendiente para la próxima sesión

## Objetivo

Conectar **cualquier** tarjeta FPGA, que UFBR la reconozca sin que el usuario
sepa cuál es, y ejecutar en ella su VHDL con herramientas libres. La PYNQ-Z2
y la Basys 3 son solo las tarjetas de prueba, no el objetivo.

Para que funcione con cualquier tarjeta sin que el programa pese mucho, UFBR
no trae cientos de tarjetas: las **descarga de internet cuando hacen falta**
y **borra las descargadas que dejan de usarse**, salvo las que el usuario
marca para mantener.

Límite físico: ninguna tarjeta dice por sí sola qué pin va a qué LED. Por JTAG
se identifica el **chip**; los pines tienen que salir de una base de datos.
«Cualquier tarjeta» significa en la práctica «cualquier tarjeta de una base
grande que se llena sola», y para las que no estén, al menos reconocer el chip.

## Estado al 2026-11-17

Rama `ufbr-v0.1`, 245 tests en verde.

### Para empezar la próxima sesión

1. **Decidir** (ver «Lo que tienes que hacer tú» y el hito R): ¿cadenas de producto USB
   observadas como fuente? ¿pines de LiteX como `documented`? ¿hay placa iCE40/ECP5?
2. **Siguiente trabajo propuesto**, a elegir:
   - conectores Pmod/Arduino como recursos (con el XDC oficial para el estándar de E/S):
     hace falta para un display de 7 segmentos real u otros módulos, y «Adaptar» podría
     ofrecerlos para los puertos que no caben en LED, interruptores y botones;
   - dibujar los `process` en el panel «Circuito lógico» (hoy se omiten; ver
     «Mejoras menores»);
   - backend iCE40 (si hay placa).
3. El ejemplo `ejemplos/siete_segmentos/` sirve como prueba rápida de punta a punta:
   `./ufbr build ejemplos/siete_segmentos/siete_seg.vhd -b digilent-pynq-z1 --program`.
   En otra tarjeta: «Adaptar» (o `./ufbr adapt ... -b <id> -o otro.vhd`) y después cargar.

### «Adaptar» (2026-11-17, tarde)

- **Botón «Adaptar»** junto a «Recordar esta tarjeta» y **`ufbr adapt`** (`f1a26f7`):
  reescribe el VHDL del editor para la tarjeta reconocida, con vista previa. Alcance elegido
  por el usuario: conexiones y lógica. Conecta por el nombre (`reloj`, `pulsador`, `luces`...)
  o la dirección; las salidas que no caben en los LED siguen por los LED RGB; si aun así no
  caben, puerto `<x>_placa`; constantes de frecuencia y números de ciclos al reloj de la
  tarjeta (`99_999_999` a 100 MHz → `124_999_999` a 125 MHz). Ver la guía, sección «Adaptar».
- **Probado en una Digilent Arty Z7-20** (serie 003017A700C3, recordada como
  `digilent-arty-z7-20`; mismo chip que la PYNQ-Z1): un contador de 100 MHz con 8 LED y el
  ejemplo de 7 segmentos, adaptados, compilados (con `--allow-unverified`: el part de LiteX
  no está verificado) y cargados. El usuario confirmó los dos. En esa tarjeta `user_led[0]`
  es LD0 y LED, SW y BTN son activos a nivel alto.
- La primera versión tiraba los bits que no cabían en los LED (el 7 segmentos perdía e, f y
  g); el usuario lo encontró y se corrigió antes del commit.
- **Part de la Arty Z7-20 verificado**: tarjeta oficial `boards/digilent-arty-z7-20.yaml`
  (como la PYNQ-Z2) con el XDC master y los board files de Digilent (MIT, fijados a un commit,
  SHA-256 en `boards/sources/SOURCES.md`). `board.xml:32` da `xc7z020clg400-1`; los 69 pines
  de `part0_pins.xml` y los 50 de LiteX coinciden. Tapa la versión de LiteX (mismo id); los
  recursos se llaman ahora `clk`, `led`, `sw`, `btn`, `led4`, `led5`, `ja_p`... `build` ya no
  pide `--allow-unverified`. El validador acepta índices consecutivos que no empiecen en 0
  (Pmod JA1..JA4). En `~/.local/share/ufbr/boards/` queda la copia de LiteX, tapada.
- **Cambiar de tarjeta con «Adaptar»**: al volver de la Arty a la PYNQ-Z1 daba error (las
  anotaciones de la Arty no valen en la Z1). Ahora las anotaciones que no valen se quitan y el
  puerto se reconecta, y `Reverter` deshace antes los `_placa` de una adaptación anterior.
  Adaptar a X y luego a Y = adaptar el original a Y (probado en los dos sentidos).
- Pendiente de «Adaptar»: los colores de los RGB salen en el orden de la tarjeta (r/g/b en
  la Arty, b/g/r en la PYNQ-Z2), no los del diseño original; sin frecuencia en una constante
  o en un comentario «N MHz», los ciclos no se escalan.

### Lo hecho el 2026-11-17

- **Hito R cerrado y probado con la PYNQ-Z1** (commits `3a52e11`, `3667c00`, docs
  `5c5182d`): recordada → «Es esta tarjeta: digilent-pynq-z1»; tras `--forget` → «Es
  una de estas», 11 candidatas, ZedBoard descartada por el USB, sin elegir sola;
  recordada de nuevo. El producto real sigue siendo «Digilent Adept USB Device».
- **Ejemplo de 7 segmentos** (`ejemplos/siete_segmentos/`, `117ddd6`): dos dígitos
  hexadecimales (SW1-SW0, BTN3-BTN0) multiplexados, en los LED porque la PYNQ-Z1 no
  tiene display. Simulado (64 valores, 0 errores) y cargado en la placa desde el CLI
  y desde la GUI («Cargar → Compilar y cargar el VHDL del editor»); el usuario
  confirmó los cuatro casos. Colores RGB citados de PYNQ v2.7.0 (`base.xdc`
  d0484b75…, `pynq/lib/rgbled.py` 86c0ce4f…).
- **Aviso falso del dibujo con `process` corregido** (`59586d9`): ver «Mejoras menores».

- **Hito 4 cerrado (2026-11-12)**: `ufbr build [--dry-run]` con los backends
  `openxc7` (libre; genera para la PYNQ-Z1 el mismo bitstream que funcionó en la
  placa, salvo la fecha de la cabecera) y `vivado` (Tcl sin probar). Las
  herramientas se encuentran también en los paquetes de apio, sin `source`.
- **Hito 5 cerrado (2026-11-12)**: tiempos de cada reloj (falla si no cumple, salvo
  `--allow-timing-fail`), aviso para relojes sacados de la lógica, ocupación, y
  errores de GHDL con la línea del VHDL original.
- **Fallo encontrado en openXC7** (ver hito 5): `fasm2frames` no era determinista.
- **Hito 6 cerrado (2026-11-12)**: `ufbr program` y `build --program`, con las
  comprobaciones de bitstream, adaptador, cable y cadena JTAG, y DONE. Probado solo
  con un openFPGALoader falso y, con la placa desconectada, los rechazos.
- **Hito 7 con la PYNQ-Z1 (2026-11-12, tarde)**: `ufbr build carrusel.vhd -b
  digilent-pynq-z1 --program` compila, comprueba y carga, y la placa hace lo que dice
  el VHDL (luz que recorre LD0..LD3 y cambia de sentido con SW0). También `program`
  con otros dos diseños, y tras apagar y encender (el adaptador pasó de 3:6 a 3:7 y se
  encontró por su número de serie). Ver «Observación sin reproducir» en el hito 7.

- Hitos 0 a 3 cerrados (modelo de tarjeta, citas con SHA-256, parser de VHDL,
  mapeo de puertos a pines). Detalles en `ufbr_guia_tecnica.pdf` y
  `ufbr_informe_tecnico.pdf` (todavía no cubren lo de esta sesión).
- `detect` y la ventana «Conexiones FPGA» (F8) **probados con una placa real el
  2026-11-11**: una PYNQ-Z1 (adaptador Digilent Adept 0403:6010, serie
  003017A93A09; cadena JTAG ARM Cortex-A9 0x4ba00477 + xc7z020 0x03727093, igual
  que `HwTest.DETECT_ZYNQ`). No hizo falta la regla udev: el nodo ya era `rw` para
  todos. El chip da 12 candidatas; al elegir `digilent-pynq-z1` se descargó y quedó
  recordada (fila verde). Sus LED, interruptores y botones coinciden pin a pin con
  `boards/Pynq-Z1/base/vivado/constraints/base.xdc` del proyecto PYNQ de Xilinx
  (tag v2.7.0, SHA-256 d0484b75…).
- **Nuevo (2026-11-11): catálogo de tarjetas de internet** (ver hito C).

## Lo que tienes que hacer tú

- [x] **Instalar el flujo libre** (2026-11-10, sin sudo, con apio 1.6.0 en
      `~/opt/apio-venv`): oss-cad-suite 2026-09-15 y openXC7 2026-09-24 en
      `~/.apio/packages/`. Activar con `source ~/opt/fpga-libre.sh`.
      Verificado: blinky VHDL → `hardware.bit` de xc7z020clg400-1 por dos rutas.
      **Probado en placa el 2026-11-12** (a mano, fuera de UFBR): PYNQ-Z1, contador a
      1 Hz con el reloj de 125 MHz (H16) + SW0/SW1/BTN0 → LD1..LD3, pines de la tarjeta
      `digilent-pynq-z1` de LiteX. Pasos: `yosys -m ghdl` (`synth_xilinx -flatten -abc9
      -arch xc7`) → `nextpnr-xilinx --chipdb …/xc7z020clg400.bin --xdc` → `fasm2frames
      --part xc7z020clg400-1` → `xc7frames2bit` → `openFPGALoader -c digilent
      --index-chain 1 x.bit` (el índice 0 de la cadena es el ARM). Para el hito 4: `ghdl --synth --out=verilog` aplana
      `std_logic_vector(0 downto 0)` a un escalar; con `yosys -m ghdl` se
      conserva `led[0]`, así que el backend abierto debe usar esa segunda ruta.
- [ ] **Regla udev** (solo si el nodo USB no es escribible; con la PYNQ-Z1 no hizo falta):
      ```
      sudo curl -fsSL -o /etc/udev/rules.d/99-openfpgaloader.rules \
          https://raw.githubusercontent.com/trabucayre/openFPGALoader/v1.1.1/99-openfpgaloader.rules
      sudo udevadm control --reload-rules && sudo udevadm trigger
      ```
      Después: conectar la placa, F8, elegir el cable y pulsar «Reconocer». Comprobar
      que la salida real de `--detect` coincide con la del código (`HwTest.DETECT_ZYNQ`)
      y que la tarjeta se descarga sola del catálogo si no está instalada.
- [ ] **Decidir**:
  - [ ] **¿Los pines de LiteX-boards cuentan como `documented`?** Hoy sí: cada pin
        se cita con `archivo:línea` y la cita se comprueba, pero LiteX-boards lo
        mantiene la comunidad, no el fabricante. Si pasan a `inferred`, todas las
        tarjetas descargadas exigirán `--allow-unverified`. (En la PYNQ-Z2 y la
        Basys 3 coinciden pin a pin con los XDC oficiales; lo comprueban los tests.)
  - [ ] ¿La dirección deducida del nombre (`user_led`, `## LEDs` → salida) sigue
        siendo `documented`, o pasa a `inferred`?
  - [ ] ¿La polaridad y el pull desconocidos siguen sin bloquear?
  - [x] ¿Se conserva la tarjeta que se «recuerda» para un cable? **Sí, desde el
        2026-11-12**: la limpieza no borra las recordadas (se calcula desde
        `probes.json` en cada limpieza); `boards remove` sí, con aviso.
  - [ ] ¿Tienes una placa iCE40 o ECP5 (iCEBreaker, ULX3S...)? Son las de flujo
        100 % libre y maduro; la serie 7 depende de openXC7.
  - [x] ~~¿Vas a instalar Vivado?~~ **No se puede** (2026-11-10): el backend Vivado
        queda como generador de Tcl/XDC sin verificación local.
- [ ] Opcional: `pynq_c.xdc` del curso (hoy se prueba con un fixture sintético) y
      el esquemático de la PYNQ-Z2 para los 8 pines de HDMI Tx.

## Hitos

### Cerrados

0. Modelo de tarjeta, `boards check`, `doctor` (2026-11-09).
1. Importador de XDC, citas con SHA-256 (2026-11-09).
2. Parser de VHDL, `ufbr ports` (2026-11-10).
3. Mapeo de puertos a pines, `ufbr map` (2026-11-10).

### C. Catálogo de tarjetas de internet — **iniciado el 2026-11-11**

Hecho:
- `ufbr.litex`: lector de un subconjunto de Python (`Py`, sin ejecutar nada) e
  importador de plataformas de LiteX-boards (`LitexImporter`): part y variantes
  de chip, `_io`, conectores (`pmoda:0`), `Subsignal`, `Inverted()`, sufijo `_n`,
  reloj por defecto y `add_period_constraint`. Cada pin, citado con sus líneas.
- `ufbr.store`: `Fetcher` (cliente HTTP de Java, sin bibliotecas nuevas),
  `LitexCatalog` (índice: una descarga de ≈1,3 MB que deja ≈130 KB),
  `BoardStore` (tarjetas en `~/.local/share/ufbr/boards`, con «mantener») y
  `BoardService` (fachada para el CLI y la GUI).
- Cobertura con el commit `38a18d0`: 261 tarjetas instalables (310 entradas
  contando variantes, de 243 archivos); 15 archivos no se reconocen.
- CLI: `boards search/install/remove/keep/unkeep/prune/update`; `detect` busca en
  internet y, si hay un solo candidato, lo descarga; `map --board <id>` descarga la
  tarjeta si está en el catálogo. Ambos borran las descargadas que no se mantienen.
- GUI: candidatos de internet en «Conexiones FPGA» y botón «Tarjetas instaladas...»
  (mantener, desinstalar, borrar las no marcadas, buscar y añadir).

Pendiente:
- [ ] Los 15 archivos que no se importan (el part sale de un `if`, de una función
      o de `{...}[variant]` dentro de otra expresión): `alientek_davincipro`,
      `colorlight_i5`, `qmtech_*`, `trenz_mf*`, `machdyne_*_ml1`, `puzhi_pz_a7xxt_kfb`...
- [ ] Conectores (Pmod, Arduino) como recursos `pmod`/`gpio`: LiteX no da su
      estándar de E/S, así que hoy no se importan como recursos.
- [ ] Otras fuentes: board files de Vivado (el importador es un stub y ya hay
      `board.xml` y `part0_pins.xml` para probarlo), XDC maestros de los fabricantes.
- [ ] Nombre y fabricante de la tarjeta: hoy salen del nombre del archivo (`inferred`).
- [ ] LiteX mete a veces los canales de los LED RGB en `user_led` (PYNQ-Z1: `user_led`
      4..9 son los dos RGB). Un `led(9 downto 0)` encendería los RGB. Separarlos
      cruzando con una segunda fuente, o avisar cuando el vector es más ancho de lo
      habitual.
- [ ] Mostrar en «Conexiones FPGA» que se está descargando la tarjeta: al recordarla
      se rehace la lista y el mensaje «Descargando...» desaparece.

### R. Reconocimiento en dos pasos — **cerrado el 2026-11-17**

Hecho:
- [x] Paso 1, chip por JTAG. Paso 2, **tarjeta por USB** (`UsbEvidence`): para cada
      candidata, recordada / producto / VID:PID / nada / contradice, con la cita.
- [x] Fuentes citadas: `boards.jsonc` de apio-definitions (`ApioBoards`, commit
      `2fd2c66`, SHA-256 `92992165…`; del apio instalado, de la copia en
      `catalog/apio-boards.jsonc` o descargado una vez) y `openFPGALoader --list-boards`
      con `--list-cables`. Relación con los id de LiteX por nombre y chip (conservadora).
- [x] iCE40 (sin IDCODE): si JTAG no da FPGA, se reconoce por la cadena de producto.
- [x] Respuesta graduada (`Verdict`): «es esta tarjeta», «es una de estas» (ordenadas),
      «solo sé el chip» → `ufbr synth <top.vhd> --part <chip>` (síntesis y celdas, sin
      bitstream). La cadena de producto ordena pero no decide sola; sin buscar en el
      catálogo, «la única» no se afirma.
- [x] GUI: veredicto con razones, lista ordenada, reconocimiento por USB y «Recordar» sin IDCODE.

Pendiente:
- [x] **Probar con la PYNQ-Z1 conectada** (2026-11-17, salió bien): recordada → «Es esta tarjeta: digilent-pynq-z1»;
      tras `--forget` → 11 candidatas, ZedBoard descartada, sin elegir sola. Comprobar que el
      producto real sigue siendo «Digilent Adept USB Device».
- [ ] **Decidir**: ¿guardar cadenas de producto observadas (la de la PYNQ-Z1 no está en apio)
      como una fuente nueva «observada por el usuario»? Hoy solo se usan fuentes publicadas.
- [ ] Backend iCE40: una iCE40 ya se reconoce, pero «Cargar»/`build` fallan sin backend.
- [ ] `ufbr synth` solo da celdas tras la síntesis; no ocupación tras colocar ni tiempos.
- [ ] La lista de USB de la GUI aún no dice qué tarjeta parece cada adaptador (el CLI sí).

### 4. Generación + `--dry-run` — **cerrado el 2026-11-12**

Hecho: `ufbr.backend` (`Backend`, `BuildPlan`, `BuildRunner`, `XdcWriter`),
backends `openxc7` y `vivado`, `ufbr build`, `ToolLocator`.

Pendiente de este hito:
- [ ] Backends libres para iCE40 (yosys `synth_ice40` + nextpnr-ice40 + icepack, PCF),
      ECP5 (nextpnr-ecp5 + ecppack, LPF) y Gowin (nextpnr-himbaechel, CST). Las
      herramientas ya están en oss-cad-suite; falta tarjeta para probarlos.
- [ ] Descargar la chipdb de openXC7 que falte (hoy el error da la URL y la huella
      está en `XILINX-PARTS-INDEX.json`), igual que las tarjetas: bajo demanda.
- [ ] Varios archivos VHDL (hoy solo el de la entidad superior).
- [ ] Las tarjetas de LiteX traen `IOStandard("3.3-V LVTTL")` en Intel: el esquema ya
      admite espacios, puntos y guiones en el estándar; tenerlo en cuenta en el
      backend de Quartus.

### 5. Lectura de los informes — **cerrado el 2026-11-12**

Hecho: `BuildReport`, `NextpnrReport`, `LogDiagnostics`, `Backend.knownIssues`,
`--allow-timing-fail`. Contrastado con logs reales: blinky (cumple), reloj
derivado de un contador (aviso), división de 16 bits (23 MHz frente a 125: falla) y
un `wait for` (errores de GHDL con su línea).

Pendiente:
- [ ] **Avisar a openXC7 del fallo de `fasm2frames`** (decide tú: es una
      publicación en su repositorio). La regla «GFAN_TIE_ROOT_GLUE» de
      `libexec/fasm2frames` elige la primera candidata de un `set` y, con
      `INT_L_X62Y146`, apunta a `INT_L_X62Y156`, que no existe. Tampoco está claro
      qué bit «glue» es el correcto cuando hay dos candidatas: probar en la placa.
      Se reproduce con este diseño (`ufbr build divisor.vhd -b digilent-pynq-z1
      --allow-timing-fail` y luego, en `build/digilent-pynq-z1/`, la orden de
      `fasm2frames` de `--dry-run` con `PYTHONHASHSEED=4`; con 0–3 funciona):

      ```vhdl
      library ieee; use ieee.std_logic_1164.all; use ieee.numeric_std.all;
      entity divisor is
        port (clk : in std_logic; sw : in std_logic_vector(1 downto 0);
              led : out std_logic_vector(3 downto 0));
      end;
      architecture a of divisor is
        signal n, d, q : unsigned(15 downto 0) := (others => '0');
      begin
        process (clk) begin
          if rising_edge(clk) then
            n <= n + 7919;
            d <= d + unsigned(sw) + 1;
            if d /= 0 then q <= n / d; end if;
          end if;
        end process;
        led <= std_logic_vector(q(3 downto 0));
      end;
      ```
- [ ] Informes de Vivado (`timing.rpt`, `utilization.rpt`): sin logs reales no se
      puede escribir el lector sin inventar el formato.
- [ ] Explicar en castellano los errores de GHDL más comunes al sintetizar
      (`wait for`, `after`, bucles sin límite...): hoy salen en inglés, tal cual.
- [ ] Ruta crítica: `critical_paths` de `report.json` sale vacío con
      nextpnr-xilinx; ver si hace falta otra opción.

### 6. `program` — **cerrado el 2026-11-12**

Hecho: `Programmer`, `XilinxBitstream`, `OpenFpgaLoader.program`, `ufbr program`,
`build --program`.

Pendiente:
- [x] Botón «Cargar» en la ventana «Conexiones FPGA» (2026-11-12): compila y carga el
      VHDL del editor o carga un `.bit`; probado en la PYNQ-Z1.
- [x] `ufbr detect --busdev <b:d> --cable <c> --remember <id>` y `--forget`
      (2026-11-12), probado con la PYNQ-Z1.
- [ ] Flash (`--write-flash`): no se ofrece. En Zynq la configuración persistente va
      por la SD o la QSPI del procesador; en Artix/Spartan por SPI. Decidir si hace falta.
- [ ] Varios chips iguales en la cadena: hoy se rechaza.
- IDCODE de una fuente citada (`openFPGALoader --list-fpga`), nunca de memoria.

### 7. Validación con placas reales — **PYNQ-Z1 hecha el 2026-11-12**

**Observación sin reproducir.** La primera carga de `carrusel.vhd` (unos minutos
después de conectar la placa; JP4 en QSPI, SD con PYNQ que no arranca en ese modo)
dejó varios LED fijos y SW0 sin efecto, con DONE alto. El **mismo** `.bit`, cargado
después, funcionó; también tras apagar y encender y cargarlo una sola vez. Descartado
con pruebas: el VHDL (simulación GHDL), la netlist de yosys (simulación con
`cells_sim.v`), la codificación del bitstream (`bitread` + `bit2fasm` contra el FASM
de nextpnr: no falta nada), el valor inicial 1 de un biestable (diseño `inicio`: LD0
a 1, LD1 a 0, correcto) y los biestables en SLICEL (los mismos que fallaron funcionan
en la segunda carga). Si vuelve a pasar: anotar cuánto tiempo llevaba encendida,
qué había cargado antes y qué LED exactamente.



- Probar el ciclo completo (reconocer → descargar → mapear → sintetizar →
  programar) con cada placa disponible. La Basys 3 ya está en el catálogo
  (`digilent-basys3`), así que deja de necesitar un YAML hecho a mano.

## Mejoras menores anotadas

- [ ] Agrupar los recursos de un solo pin (audio, Raspberry Pi, HDMI) del XDC.
- [ ] Importar `PULLUP`/`DRIVE` (Basys 3 los usa en PS/2; en LiteX, `Misc(...)`).
- [ ] Frecuencias que no son números redondos: un periodo de 83,333 ns da 12 000 048 Hz.
- [ ] Construir el catálogo tarda ≈8 s (valida 310 tarjetas con el esquema); se
      hace una vez y en segundo plano, pero podría validarse solo al instalar.
- [x] Documentación: guía e informe técnico de UFBR (LaTeX) actualizados con los hitos
      4 a 6 el 2026-11-12 (código del commit `a4501f5`).
- [x] **GUI de VHDLLearn, «Circuito lógico»: aviso falso con `process`** (visto el
      2026-11-17 con `siete_seg_gui.vhd`, que GHDL da por correcto). **Arreglo mínimo
      hecho en `59586d9`**: `Design.assignedInSkipped`, y el aviso dice «se asigna dentro
      de un bloque que aún no se dibuja (línea N)». **Queda lo mejor**: dibujar el
      `process`. `VhdlParser`
      omite los `process` (`VhdlParser.java:693`, «aún no se dibujan»), así que
      `NetlistBuilder` (`NetlistBuilder.java:357`) no ve las asignaciones hechas dentro
      y avisa «La señal 'alto' se usa pero nunca se le asigna un valor». Mínimo: contar
      como asignadas las señales que aparecen a la izquierda de `<=` dentro de un
      `process` omitido, para que no salga el aviso. Mejor: dibujar el `process` como
      una caja (registro si tiene `rising_edge`) con sus entradas y salidas.

## Cómo retomar

```sh
cd ~/VHDL_learn/VHDLLearn
git switch ufbr-v0.1
mvn package                    # 245 tests
./ufbr boards check            # ✔ boards/pynq-z2.yaml
./ufbr boards search basys     # descarga el catálogo la primera vez
./ufbr boards list             # incluidas y descargadas
./ufbr build top.vhd -b digilent-pynq-z1 --dry-run
```

Las tarjetas descargadas y el catálogo están en `~/.local/share/ufbr/`
(`UFBR_DATA` lo cambia). Los tests usan `target/ufbr-test-data` y un internet falso.
