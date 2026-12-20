# Display de 7 segmentos (PYNQ-Z1)

Muestra en hexadecimal, en un display de dos dígitos multiplexado, el valor de
6 bits formado por los interruptores y los botones:

- dígito alto = SW1 SW0 (0..3)
- dígito bajo = BTN3 BTN2 BTN1 BTN0 (0..F)

La PYNQ-Z1 no tiene display de 7 segmentos, así que el diseño saca los
segmentos por los LED y alterna los dígitos cada segundo (en un display real
se alternarían muy deprisa). Para un display real basta con bajar
`CICLOS_DIGITO` y llevar los segmentos y la selección de dígito a sus pines.

| Segmento | a | b | c | d | e | f | g |
|---|---|---|---|---|---|---|---|
| LED | LD0 | LD1 | LD2 | LD3 | LD4 azul | LD5 azul | LD5 rojo |

**LD4 verde** encendido = se está mostrando el dígito alto (interruptores).

Los colores de los LED RGB salen de dos archivos oficiales del proyecto PYNQ
v2.7.0: `boards/Pynq-Z1/base/vivado/constraints/base.xdc` (pin → bit,
SHA-256 `d0484b75…`) y `pynq/lib/rgbled.py` (bit → color: azul 1, verde 2,
rojo 4; SHA-256 `86c0ce4f…`).

## Simular

```sh
mkdir -p sim && cd sim
ghdl -a --std=08 ../siete_seg.vhd ../siete_seg_tb.vhd
ghdl -e --std=08 siete_seg_tb
ghdl -r --std=08 siete_seg_tb      # «Fin: 64 valores, 0 con error»
```

El banco de pruebas recorre los 64 valores y compara los dos dígitos con una
tabla escrita aparte. (El aviso `metavalue detected` en t = 0 es normal.)

## Cargar en la PYNQ-Z1

Desde la raíz del repositorio, con la tarjeta conectada y recordada:

```sh
./ufbr build ejemplos/siete_segmentos/siete_seg.vhd --board digilent-pynq-z1 --program
```

O en VHDLLearn: abrir `siete_seg.vhd`, botón **FPGA**, elegir la tarjeta y
**Cargar ▾ → Compilar y cargar el VHDL del editor**.

Probado el 2026-11-17 en una PYNQ-Z1, desde el CLI y desde la GUI: 5,3 s de
compilación, 260 MHz alcanzables frente a los 125 del reloj, y los cuatro casos
de prueba (00, 01, 10 y 08) se vieron como se esperaba.
