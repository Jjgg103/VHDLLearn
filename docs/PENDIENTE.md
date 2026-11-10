# UFBR: pendiente para la próxima sesión

Estado al 2026-11-09: rama `ufbr-v0.1`, hitos 0 y 1 cerrados (último commit de
código `06e75ee`), 68 tests en verde. Detalles en `ufbr_guia_tecnica.pdf` y
`ufbr_informe_tecnico.pdf`.

## Lo que tienes que hacer tú

- [x] **Instalar el flujo libre** (2026-11-10, sin sudo, con apio 1.6.0 en
      `~/opt/apio-venv`): oss-cad-suite 2026-09-15 (yosys 0.63 + `ghdl.so`,
      nextpnr ice40/ecp5/himbaechel, icestorm, trellis, openFPGALoader 1.1.1)
      y openXC7 2026-09-24 (nextpnr-xilinx, fasm2frames, xc7frames2bit) en
      `~/.apio/packages/`. Activar con `source ~/opt/fpga-libre.sh` (añade al
      final del PATH para no tapar `/usr/bin/ghdl` 6.0.0). `./ufbr doctor`:
      todo ✔ salvo las suites de fabricante.
      - Verificado: blinky VHDL → `hardware.bit` de xc7z020clg400-1 (PYNQ-Z2)
        por dos rutas: `ghdl --synth --out=verilog` + apio, y
        `yosys -m ghdl` → nextpnr-xilinx → fasm2frames → xc7frames2bit.
        El FASM configura solo las IOB de H16 (entrada) y R14 (salida).
      - Sin probar en placa. Para programar por USB sin root hará falta una
        regla udev (sudo) cuando haya tarjeta.
      - Para el hito 4: `ghdl --synth --out=verilog` aplana `std_logic_vector(0
        downto 0)` a un puerto escalar (`led`, no `led[0]`); con `yosys -m ghdl`
        se conserva `led[0]`. El backend abierto debe usar la segunda ruta, con
        el yosys de oss-cad-suite (su `ghdl.so` va con su propio GHDL 7.0-dev).
- [ ] **Conseguir `pynq_c.xdc`** (material del curso con `<???>`). Hoy se prueba
      con un fixture sintético.
- [ ] **Decidir**:
  - [ ] ¿La dirección deducida del encabezado (`##LEDs` → salida) sigue siendo
        `documented`, o pasa a `inferred`? Si pasa a `inferred`, usar LEDs y
        botones exigirá `--allow-unverified`.
  - [ ] ¿La polaridad y el pull desconocidos siguen sin bloquear? En v0.1 no se
        genera nada con ellos.
  - [ ] ¿Tienes una placa iCE40 o ECP5 (iCEBreaker, ULX3S...) para probar el
        flujo 100 % libre? Para la PYNQ-Z2 y la Basys 3 (serie 7) el flujo
        libre depende de openXC7, que es menos maduro.
  - [x] ~~¿Vas a instalar Vivado?~~ **No se puede instalar Vivado** (2026-11-10).
        El backend Vivado queda como generador de Tcl/XDC sin verificación
        local; el bitstream de PYNQ-Z2 / Basys 3 depende de openXC7
        (nextpnr-xilinx + Project X-Ray), que no está en los repos de
        Debian/Kali y hay que instalar aparte.
- [ ] **Opcional**: el esquemático de la PYNQ-Z2, o una medición en la placa,
      para resolver los 8 pines de HDMI Tx (el XDC dice `TMDS_33` y
      `part0_pins.xml` dice `LVCMOS33`).

- [ ] **Para usar la ventana «Conexiones FPGA» con una placa real** (una vez, con sudo):
      ```
      sudo curl -fsSL -o /etc/udev/rules.d/99-openfpgaloader.rules \
          https://raw.githubusercontent.com/trabucayre/openFPGALoader/v1.1.1/99-openfpgaloader.rules
      sudo udevadm control --reload-rules && sudo udevadm trigger
      ```
      Después, conectar la placa, F8 → elegir el cable → Reconocer. Comprobar que la
      salida real de `--detect` coincide con la del código fuente (HwTest.DETECT_ZYNQ).

## Siguientes hitos

1. ~~**Hito 2. Parser de VHDL**~~ **cerrado el 2026-11-10** (`ufbr.hdl`,
   `vhdl.ConstEval`, `ufbr ports`; 96 tests). Rangos, genéricos, constantes y
   atributos; validación con GHDL; errores con `archivo:línea[:columna]`.
   Comprobado: la GUI ve lo mismo que antes en un corpus de 4 archivos, y los
   anchos coinciden con `ghdl --synth` en 2 diseños con genéricos encadenados.
   Queda fuera: constantes de paquetes propios (`use work.pkg.all`), que exigiría
   analizar varios archivos; la entidad superior es la primera del archivo.
2. ~~**Hito 3. Mapeo**~~ **cerrado el 2026-11-10** (`ufbr.mapping`, `ufbr map`;
   120 tests). Convenciones, anotaciones `-- ufbr:`, regla de confianza con
   `--allow-unverified`, pines compartidos y tabla. Comprobado: el XDC sacado de
   la tabla de un diseño de 12 bits pasa por nextpnr-xilinx sin errores y
   configura la IOB de cada pin.
3. **Hito 4. Generación + `--dry-run`**
   - Interfaz `Backend`; cada backend genera sus restricciones (XDC, PCF, LPF).
   - Primeros backends: abierto (GHDL → yosys → nextpnr) y Vivado (Tcl
     non-project).
   - Usar `read_vhdl -vhdl2008`, para coincidir con `ghdl --std=08`.
4. **Hito 5. Ejecución y lectura de los informes**
   - Contrastar el parser de logs con logs reales.
5. **Hito 6. `detect` y `program`** — `detect` y la ventana «Conexiones FPGA» de la
   GUI hechos el 2026-11-10 (sin probar con placa); falta `program`.
   - openFPGALoader por defecto.
   - Sacar los IDCODE de una fuente citada (p. ej. `openFPGALoader --list-fpga`),
     nunca de memoria.
   - En Zynq la cadena JTAG muestra también el DAP del ARM.
6. **Hito 7. Basys 3**
   - El XDC ya está en `boards/sources/basys3/`.
   - El part sale de los board files de Digilent (`Digilent/vivado-boards`),
     que hay que descargar.

## Mejoras menores anotadas

- [ ] Importador de board files de Vivado: hoy es un stub, y ya tenemos
      `board.xml` y `part0_pins.xml` para probarlo.
- [ ] Agrupar los recursos de un solo pin (audio, Raspberry Pi, HDMI).
- [ ] Importar `PULLUP`/`DRIVE` (Basys 3 los usa en PS/2).
- [ ] Frecuencias que no son números redondos: un periodo de 83,333 ns da
      12 000 048 Hz.
- [ ] Documentación: completar en `docs/ARCHITECTURE.md` la sección «Cómo
      agregar un backend» (hito 4).

## Cómo retomar

```sh
cd ~/VHDL_learn/VHDLLearn
git switch ufbr-v0.1
mvn package          # 68 tests
./ufbr boards check  # ✔ boards/pynq-z2.yaml
```
