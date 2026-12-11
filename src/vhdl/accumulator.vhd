-- Simple accumulator with adder (VHDL)
-- Parameters: WIDTH (default 8)

library ieee;
use ieee.std_logic_1164.all;
use ieee.numeric_std.all;

entity accumulator is
    generic (
        WIDTH : positive := 8
    );
    port (
        clk  : in  std_logic;
        rst  : in  std_logic;
        en   : in  std_logic;
        din  : in  std_logic_vector(WIDTH - 1 downto 0);
        dout : out unsigned(WIDTH - 1 downto 0)
    );
end entity;

architecture rtl of accumulator is
    signal sum : unsigned(WIDTH - 1 downto 0) := (others => '0');
begin
    process (clk)
    begin
        if rising_edge(clk) then
            if rst = '1' then
                sum <= (others => '0');
            elsif en = '1' then
                sum <= sum + unsigned(din);
            end if;
        end if;
    end process;

    dout <= sum;
end architecture;
