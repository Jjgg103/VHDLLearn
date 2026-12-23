# Avisos de terceros

La licencia MIT de este repositorio cubre el código y la documentación propios. Estos archivos son
de terceros y conservan su licencia:

| Archivos | Origen | Licencia |
|---|---|---|
| `boards/sources/basys3/`, `boards/sources/digilent-arty-z7-20/*.xdc` | [Digilent/digilent-xdc](https://github.com/Digilent/digilent-xdc) | MIT (`licencias/Digilent-MIT.txt`) |
| `boards/sources/digilent-arty-z7-20/board-files-A.0/` | [Digilent/vivado-boards](https://github.com/Digilent/vivado-boards) | MIT (en la cabecera de cada archivo) |
| `src/test/resources/ufbr/litex/*.py` | [litex-hub/litex-boards](https://github.com/litex-hub/litex-boards) | BSD-2-Clause (`licencias/LiteX-boards-BSD-2-Clause.txt`; autores en cada archivo) |
| `src/test/resources/ufbr/apio/boards-2fd2c66.jsonc` | [FPGAwars/apio-definitions](https://github.com/FPGAwars/apio-definitions) | GPL-3.0 (`licencias/GPL-3.0.txt`) |

El archivo de apio es un dato de prueba sin modificar: no se enlaza con el programa ni va en el jar.
Las listas de `src/test/resources/ufbr/openfpgaloader/` son salidas de
[openFPGALoader](https://github.com/trabucayre/openFPGALoader) (Apache-2.0), que no está incluido.

**PYNQ-Z2 (TUL).** `boards/pynq-z2.yaml` cita documentos de TUL que no se distribuyen, porque TUL no
indica una licencia que lo permita. Se descargan de su sitio con `boards/sources/descargar_tul.sh`.

## Bibliotecas que Maven incluye en el jar

| Biblioteca | Licencia |
|---|---|
| Jackson (YAML, databind, core, annotations) y networknt json-schema-validator | Apache-2.0 |
| SnakeYAML, ITU (`com.ethlo.time`) | Apache-2.0 |
| SLF4J | MIT |

JUnit (EPL-2.0) solo se usa en las pruebas.
