## FIXTURE SINTÉTICO para los tests de UFBR. NO es el pynq_c.xdc del curso ni una fuente de verdad.
## Imita su formato: algunos datos se sustituyeron por <???> para que el alumno los complete.
## Los pines conocidos se copiaron de boards/sources/pynq-z2/PYNQ-Z2_v1.0.xdc.

## Clock signal 125 MHz
set_property -dict { PACKAGE_PIN H16   IOSTANDARD LVCMOS33 } [get_ports { sysclk }];
create_clock -add -name sys_clk_pin -period <???> -waveform {0 4} [get_ports { sysclk }];

##LEDs
set_property -dict { PACKAGE_PIN R14   IOSTANDARD LVCMOS33 } [get_ports { led[0] }];
set_property -dict { PACKAGE_PIN <???> IOSTANDARD LVCMOS33 } [get_ports { led[1] }];
set_property -dict { PACKAGE_PIN N16   IOSTANDARD <???>    } [get_ports { led[2] }];
set_property -dict { PACKAGE_PIN M14   IOSTANDARD LVCMOS33 } [get_ports { led[3] }];

##Buttons
set_property PACKAGE_PIN D19 [get_ports { btn[0] }]
set_property IOSTANDARD LVCMOS33 [get_ports { btn[0] }]
set_property -dict { PACKAGE_PIN D20   IOSTANDARD LVCMOS33 } [get_ports { <???> }];
