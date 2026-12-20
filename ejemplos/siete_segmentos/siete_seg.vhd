-- Display de 7 segmentos de dos dígitos hexadecimales, multiplexado.
--
-- Muestra el valor de 6 bits formado por los interruptores y los botones:
--   dígito alto = SW1 SW0          (0..3)
--   dígito bajo = BTN3 BTN2 BTN1 BTN0 (0..F)
--
-- Un display real de dos dígitos comparte los 7 segmentos y enciende un
-- dígito cada vez, alternando tan rápido que se ven los dos (multiplexado).
-- Aquí el cambio de dígito es lento (CICLOS_DIGITO ciclos de reloj, 1 s a
-- 125 MHz) para poder leerlo en los LED de la PYNQ-Z1, que no tiene display:
--
--      a
--    f   b        led(0) LD0       = a
--      g          led(1) LD1       = b
--    e   c        led(2) LD2       = c
--      d          led(3) LD3       = d
--                 led(4) LD4 azul  = e
--                 led(5) LD4 verde = se está mostrando el dígito ALTO (SW)
--                 led(6) LD4 rojo  = apagado
--                 led(7) LD5 azul  = f
--                 led(8) LD5 verde = apagado
--                 led(9) LD5 rojo  = g
--
-- Las salidas seg y dig son las que irían a un display real (por ejemplo un
-- PmodSSD); en la PYNQ-Z1 quedan sin conectar.

library ieee;
use ieee.std_logic_1164.all;
use ieee.numeric_std.all;

entity siete_seg is
  generic (
    CICLOS_DIGITO : positive := 125_000_000   -- tiempo que se muestra cada dígito
  );
  port (
    clk : in  std_logic;                      -- 125 MHz
    sw  : in  std_logic_vector(1 downto 0);
    btn : in  std_logic_vector(3 downto 0);
    led : out std_logic_vector(9 downto 0)
  );
end entity;

architecture rtl of siete_seg is

  -- Decodificador hexadecimal: devuelve "gfedcba", '1' = segmento encendido.
  function hex7(n : unsigned(3 downto 0)) return std_logic_vector is
  begin
    case to_integer(n) is
      when 16#0# => return "0111111";
      when 16#1# => return "0000110";
      when 16#2# => return "1011011";
      when 16#3# => return "1001111";
      when 16#4# => return "1100110";
      when 16#5# => return "1101101";
      when 16#6# => return "1111101";
      when 16#7# => return "0000111";
      when 16#8# => return "1111111";
      when 16#9# => return "1101111";
      when 16#A# => return "1110111";
      when 16#B# => return "1111100";   -- b
      when 16#C# => return "0111001";
      when 16#D# => return "1011110";   -- d
      when 16#E# => return "1111001";
      when others => return "1110001";  -- F
    end case;
  end function;

  signal cuenta : natural range 0 to CICLOS_DIGITO - 1 := 0;
  signal alto   : std_logic := '0';                 -- '1' = dígito alto
  signal valor  : unsigned(5 downto 0);
  signal cifra  : unsigned(3 downto 0);
  signal seg    : std_logic_vector(6 downto 0);     -- gfedcba

begin

  valor <= unsigned(sw & btn);

  -- Alterna el dígito cada CICLOS_DIGITO ciclos.
  process (clk)
  begin
    if rising_edge(clk) then
      if cuenta = CICLOS_DIGITO - 1 then
        cuenta <= 0;
        alto   <= not alto;
      else
        cuenta <= cuenta + 1;
      end if;
    end if;
  end process;

  cifra <= "00" & valor(5 downto 4) when alto = '1' else valor(3 downto 0);
  seg   <= hex7(cifra);

  led(0) <= seg(0);   -- a
  led(1) <= seg(1);   -- b
  led(2) <= seg(2);   -- c
  led(3) <= seg(3);   -- d
  led(4) <= seg(4);   -- e  (LD4 azul)
  led(5) <= alto;     -- LD4 verde: dígito alto
  led(6) <= '0';      -- LD4 rojo
  led(7) <= seg(5);   -- f  (LD5 azul)
  led(8) <= '0';      -- LD5 verde
  led(9) <= seg(6);   -- g  (LD5 rojo)

end architecture;
