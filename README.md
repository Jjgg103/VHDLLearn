# VHDLLearn + UFBR

**VHDLLearn** es un entorno gráfico para aprender VHDL: editor, dibujo del
circuito y simulación con GHDL. Ver `docs/guia_tecnica.pdf`.

**UFBR** (*Universal FPGA Board Recognition*) es su línea de comandos para
llevar un diseño a una tarjeta real. Escribes solo VHDL; UFBR aporta el part,
los pines y las restricciones a partir de una base de tarjetas con fuentes
citadas. Es independiente del fabricante: Vivado es un backend opcional y el
objetivo es un flujo libre (GHDL → yosys → nextpnr → openFPGALoader).
Ver `docs/ARCHITECTURE.md`.

## Compilar

```sh
mvn package                      # compila, ejecuta los tests y genera el jar
java -jar target/VHDLLearn-1.0-SNAPSHOT.jar      # abre la GUI
./ufbr help                      # CLI de UFBR
```

Requiere Java 25. GHDL es opcional, para validar la sintaxis.

## Uso de UFBR (v0.1 en desarrollo)

```sh
./ufbr doctor                    # qué herramientas libres y de fabricante hay instaladas
./ufbr boards                    # tarjetas conocidas
./ufbr boards show pynq-z2       # FPGA, relojes, recursos y confianza de cada dato
./ufbr boards check              # valida esquema, reglas y que cada cita sea real
./ufbr import tarjeta.xdc --id mi-tarjeta -o boards/mi-tarjeta.yaml   # borrador desde un XDC master
```

Próximamente (hitos 2 a 6):

```sh
./ufbr build top.vhd --board pynq-z2 [--dry-run] [--program] [--allow-unverified]
./ufbr detect
./ufbr program build/top_pynq-z2/top.bit --board pynq-z2
```

## Seguridad del hardware

Un pin o un estándar de E/S equivocado puede dañar la tarjeta. Por eso UFBR solo
construye o programa con datos `verified` o `documented`, y cada dato documentado
cita el archivo y la línea de donde sale. `ufbr boards check` comprueba que esas
líneas contengan de verdad ese pin.
