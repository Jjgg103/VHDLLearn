# UFBR: pendiente para la próxima sesión

Estado al 2026-11-09: rama `ufbr-v0.1`, hitos 0 y 1 cerrados (último commit de
código `06e75ee`), 68 tests en verde. Detalles en `ufbr_guia_tecnica.pdf` y
`ufbr_informe_tecnico.pdf`.

## Lo que tienes que hacer tú

- [ ] **Instalar el flujo libre.** Hace falta tu contraseña de sudo:
      ```
      sudo apt install -y yosys yosys-plugin-ghdl nextpnr-ice40 fpga-icestorm nextpnr-ecp5 fpga-trellis openfpgaloader
      ```
      Comprueba con `./ufbr doctor`.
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
  - [ ] ¿Vas a instalar Vivado en esta máquina (versión) o en otra? Sin Vivado
        ni openXC7, el criterio «produce un bitstream de PYNQ-Z2» no se puede
        verificar aquí.
- [ ] **Opcional**: el esquemático de la PYNQ-Z2, o una medición en la placa,
      para resolver los 8 pines de HDMI Tx (el XDC dice `TMDS_33` y
      `part0_pins.xml` dice `LVCMOS33`).

## Siguientes hitos

1. **Hito 2. Parser de VHDL**
   - Extender `VhdlParser`/`Design.Decl` con el rango (`msb`, `lsb`,
     `downto`/`to`) sin romper la GUI.
   - Resolver genéricos con valor por defecto en los anchos.
   - Validar con `GhdlRunner.check()` si GHDL está instalado.
   - Errores con línea.
2. **Hito 3. Mapeo**
   - Convenciones (`clk`, `led`, `sw`, `btn`, `rgb`, `uart_*`) y anotaciones
     `-- ufbr: port=... resource=...`.
   - Regla de confianza con `--allow-unverified` y una advertencia visible.
   - Rechazar dos puertos sobre el mismo pin físico (Pmod A / Raspberry Pi
     comparten pines).
   - Tabla de mapeo.
3. **Hito 4. Generación + `--dry-run`**
   - Interfaz `Backend`; cada backend genera sus restricciones (XDC, PCF, LPF).
   - Primeros backends: abierto (GHDL → yosys → nextpnr) y Vivado (Tcl
     non-project).
   - Usar `read_vhdl -vhdl2008`, para coincidir con `ghdl --std=08`.
4. **Hito 5. Ejecución y lectura de los informes**
   - Contrastar el parser de logs con logs reales.
5. **Hito 6. `detect` y `program`**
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
