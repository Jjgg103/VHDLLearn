-- Banco de pruebas de siete_seg: recorre los 64 valores de SW/BTN y comprueba,
-- para cada uno, los segmentos del dígito bajo y del alto contra una tabla
-- escrita aparte (no con la misma función del diseño).

library ieee;
use ieee.std_logic_1164.all;
use ieee.numeric_std.all;

entity siete_seg_tb is
end entity;

architecture sim of siete_seg_tb is

  constant T     : time     := 8 ns;   -- 125 MHz
  constant CICLOS : positive := 4;     -- dígito corto para simular

  -- "gfedcba" esperado para cada cifra 0..F
  type tabla_t is array (0 to 15) of std_logic_vector(6 downto 0);
  constant ESPERADO : tabla_t := (
    "0111111", "0000110", "1011011", "1001111", "1100110", "1101101", "1111101", "0000111",
    "1111111", "1101111", "1110111", "1111100", "0111001", "1011110", "1111001", "1110001");

  signal clk : std_logic := '0';
  signal sw  : std_logic_vector(1 downto 0) := "00";
  signal btn : std_logic_vector(3 downto 0) := "0000";
  signal led : std_logic_vector(9 downto 0);
  signal fin : boolean := false;

  -- Reconstruye "gfedcba" a partir de los LED.
  function segmentos(l : std_logic_vector(9 downto 0)) return std_logic_vector is
  begin
    return l(9) & l(7) & l(4) & l(3) & l(2) & l(1) & l(0);
  end function;

begin

  clk <= not clk after T / 2 when not fin;

  dut : entity work.siete_seg
    generic map (CICLOS_DIGITO => CICLOS)
    port map (clk => clk, sw => sw, btn => btn, led => led);

  process
    variable errores : natural := 0;
    variable bajo_ok, alto_ok : boolean;
  begin
    for v in 0 to 63 loop
      sw  <= std_logic_vector(to_unsigned(v / 16, 2));
      btn <= std_logic_vector(to_unsigned(v mod 16, 4));
      bajo_ok := false;
      alto_ok := false;
      -- en 2 periodos de dígito se ven los dos dígitos
      for c in 1 to 2 * CICLOS + 1 loop
        wait until rising_edge(clk);
        wait for 1 ns;
        if led(5) = '0' then
          bajo_ok := segmentos(led) = ESPERADO(v mod 16);
        else
          alto_ok := segmentos(led) = ESPERADO(v / 16);
        end if;
        assert led(6) = '0' and led(8) = '0' report "LED rojo de LD4 o verde de LD5 encendido" severity error;
      end loop;
      if not (bajo_ok and alto_ok) then
        errores := errores + 1;
        report "valor " & integer'image(v) & ": dígito bajo " & boolean'image(bajo_ok)
               & ", alto " & boolean'image(alto_ok) severity error;
      end if;
    end loop;
    report "Fin: 64 valores, " & integer'image(errores) & " con error" severity note;
    fin <= true;
    wait;
  end process;

end architecture;
