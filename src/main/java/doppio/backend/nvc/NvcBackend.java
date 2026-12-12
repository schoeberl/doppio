package doppio.backend.nvc;

import doppio.backend.SimulatorBackend;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Note that NVC is event driven, so the NVC simulation uses a 3 ns clock period and uses the following phases:
 * |-------------|------|------|-----|-----|
 * | time        | 1ns  | 1ns  | 2ns | 3ns |
 * | clk         | low  | low  |high | low |
 * |doppio action| read | write|step |step |

 * Then the next cycle starts at 4ns (start+3ns).

 * Also since NVC has multi-state support, but doppio is 2 value,
 * so all other states besides low and high (0 / L and 1 / H) are set to 0.
 */
public final class NvcBackend implements SimulatorBackend, AutoCloseable {
    static final String TESTBENCH_ENTITY = "doppio_nvc_tb";

    private final NvcConfig config;
    private final Map<String, NvcConfig.ConfigPort> ports;
    // Values observed before the latest step(), used by previous*().
    private final Map<String, BigInteger> previousValues = new HashMap<>();
    private final Process simulation;
    private final BufferedWriter commands;
    private final BufferedReader responses;
    private long currentTime;

    public NvcBackend(NvcConfig config) {
        if (config == null) {
            throw new NullPointerException("config");
        }
        this.config = config;
        this.ports = indexPorts(config);
        try {
            Path buildDir = buildSimulation();
            simulation = new ProcessBuilder(runCommand())
                    .directory(buildDir.toFile())
                    .redirectError(ProcessBuilder.Redirect.INHERIT)
                    .start();
            commands = new BufferedWriter(new OutputStreamWriter(simulation.getOutputStream(), StandardCharsets.UTF_8));
            responses = new BufferedReader(new InputStreamReader(simulation.getInputStream(), StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("failed to start NVC simulation", e);
        } catch (IOException e) {
            throw new IllegalStateException("failed to start NVC simulation", e);
        }
    }

    @Override
    public long time() {
        return currentTime;
    }

    @Override
    public long read(String portName) {
        return asLong(readBigInteger(portName));
    }

    @Override
    public void write(String portName, long value) {
        write(portName, new BigInteger(Long.toUnsignedString(value)));
    }

    @Override
    public BigInteger readBigInteger(String portName) {
        requirePort(portName);
        return command("read " + portName);
    }

    @Override
    public void write(String portName, BigInteger value) {
        NvcConfig.ConfigPort port = requirePort(portName);
        if (port.direction() == NvcConfig.Direction.OUTPUT) {
            throw new IllegalArgumentException("cannot write output port: " + portName);
        }
        if (value.signum() < 0 || value.bitLength() > port.width()) {
            throw new IllegalArgumentException("value does not fit unsigned " + port.width() + "-bit port: " + portName);
        }
        // hread expects exactly one hex digit per 4 bits of the port.
        String hex = value.toString(16);
        command("write " + portName + " " + "0".repeat((port.width() + 3) / 4 - hex.length()) + hex);
    }

    @Override
    public long previous(String portName) {
        return asLong(previousBigInteger(portName));
    }

    @Override
    public BigInteger previousBigInteger(String portName) {
        requirePort(portName);
        return previousValues.getOrDefault(portName, BigInteger.ZERO);
    }

    @Override
    public void step() {
        previousValues.clear();
        for (String port : ports.keySet()) {
            previousValues.put(port, readBigInteger(port));
        }
        command("step");
        currentTime++;
    }

    @Override
    public void close() {
        try {
            if (simulation.isAlive()) {
                command("finish");
                simulation.waitFor();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            simulation.destroyForcibly();
        }
    }

    private static long asLong(BigInteger value) {
        if (value.bitLength() > 64) {
            throw new ArithmeticException("port value exceeds 64 bits; use readBigInteger");
        }
        return value.longValue();
    }

    /** Writes the testbench, then analyses and elaborates it with the DUT sources. */
    private Path buildSimulation() throws IOException, InterruptedException {
        Path buildDir = config.buildDir().toAbsolutePath().normalize();
        Files.createDirectories(buildDir);
        Path testbench = buildDir.resolve(TESTBENCH_ENTITY + ".vhd");
        Files.writeString(testbench, testbenchSource(), StandardCharsets.UTF_8);

        List<String> command = new ArrayList<>();
        command.add(config.nvcCommand());
        command.add("--std=2008");
        command.add("-a");
        for (Path source : config.sourceFiles()) {
            Path absolute = source.toAbsolutePath().normalize();
            if (!Files.isRegularFile(absolute)) {
                throw new IllegalArgumentException("VHDL source file not found: " + absolute);
            }
            command.add(absolute.toString());
        }
        command.add(testbench.toString());
        command.add("-e");
        command.add(TESTBENCH_ENTITY);

        // NVC keeps the work library in ./work, so every step runs inside buildDir.
        Process build = new ProcessBuilder(command)
                .directory(buildDir.toFile())
                .redirectErrorStream(true)
                .start();
        String output;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(build.getInputStream(), StandardCharsets.UTF_8))) {
            output = reader.lines().collect(Collectors.joining(System.lineSeparator()));
        }
        int exit = build.waitFor();
        if (exit != 0) {
            throw new IllegalStateException("NVC build failed:\n" + output);
        }
        return buildDir;
    }

    private List<String> runCommand() {
        List<String> command = new ArrayList<>();
        command.add(config.nvcCommand());
        command.add("--std=2008");
        command.add("-r");
        command.add(TESTBENCH_ENTITY);
        if (config.traceEnabled()) {
            command.add("--format=vcd");
            command.add("--wave=" + config.traceFile());
        }
        return command;
    }

    private BigInteger command(String text) {
        try {
            // Always "\n": BufferedWriter.newLine() would send "\r\n" on Windows.
            commands.write(text);
            commands.write('\n');
            commands.flush();
            String response = responses.readLine();
            if (response == null) {
                throw new IllegalStateException("NVC simulation exited while handling command: " + text);
            }
            if (response.equals("OK")) {
                return BigInteger.ZERO;
            }
            if (response.startsWith("OK ")) {
                return new BigInteger(response.substring(3), 16);
            }
            if (response.startsWith("ERR ")) {
                throw new IllegalStateException(response.substring(4));
            }
            throw new IllegalStateException("unexpected NVC response: " + response);
        } catch (IOException e) {
            throw new IllegalStateException("failed to communicate with NVC simulation", e);
        }
    }

    private NvcConfig.ConfigPort requirePort(String portName) {
        NvcConfig.ConfigPort port = ports.get(portName);
        if (port == null) {
            throw new IllegalArgumentException("unknown NVC port: " + portName);
        }
        return port;
    }

    private static Map<String, NvcConfig.ConfigPort> indexPorts(NvcConfig config) {
        vhdlIdentifier(config.topEntity());
        vhdlIdentifier(config.clockPort());
        Map<String, NvcConfig.ConfigPort> indexed = new HashMap<>();
        // VHDL identifiers are case-insensitive, so "Din" and "din" are the same port.
        Map<String, String> folded = new HashMap<>();
        for (NvcConfig.ConfigPort port : config.ports()) {
            vhdlIdentifier(port.name());
            String previous = folded.put(port.name().toLowerCase(Locale.ROOT), port.name());
            if (previous != null) {
                throw new IllegalArgumentException("duplicate NVC port: " + port.name());
            }
            indexed.put(port.name(), port);
        }
        if (indexed.isEmpty()) {
            throw new IllegalArgumentException("NvcConfig must include at least one port");
        }
        if (folded.containsKey(config.clockPort().toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("clock port is controlled by the backend: " + config.clockPort());
        }
        return Map.copyOf(indexed);
    }

    /** Accepts VHDL basic identifiers, which are safe in generated code and string literals. */
    private static String vhdlIdentifier(String name) {
        if (!name.matches("[A-Za-z](_?[A-Za-z0-9])*")) {
            throw new IllegalArgumentException("unsupported VHDL identifier: " + name);
        }
        return name;
    }

    private static String signalName(NvcConfig.ConfigPort port) {
        return "doppio_p_" + port.name();
    }

    private static String vhdlType(NvcConfig.ConfigPort port) {
        if (port.type() == NvcConfig.VhdlType.STD_LOGIC) {
            return "std_logic";
        }
        return port.type().vhdlName() + "(" + (port.width() - 1) + " downto 0)";
    }

    /** The port's testbench signal as a std_logic_vector expression. */
    private static String asVector(NvcConfig.ConfigPort port) {
        String signal = signalName(port);
        return switch (port.type()) {
            case STD_LOGIC -> "std_logic_vector'(0 => " + signal + ")";
            case STD_LOGIC_VECTOR -> signal;
            case UNSIGNED, SIGNED -> "std_logic_vector(" + signal + ")";
        };
    }

    /** Converts the std_logic_vector variable value to the port's type. */
    private static String fromVector(NvcConfig.ConfigPort port, String value) {
        return switch (port.type()) {
            case STD_LOGIC -> value + "(0)";
            case STD_LOGIC_VECTOR -> value;
            case UNSIGNED -> "unsigned(" + value + ")";
            case SIGNED -> "signed(" + value + ")";
        };
    }

    String testbenchSource() {
        StringBuilder vhdl = new StringBuilder();
        vhdl.append("-- Generated by doppio.backend.nvc.NvcBackend. Do not edit.\n");
        vhdl.append("library ieee;\n");
        vhdl.append("use ieee.std_logic_1164.all;\n");
        vhdl.append("use ieee.numeric_std.all;\n");
        vhdl.append("use std.textio.all;\n\n");
        vhdl.append("entity ").append(TESTBENCH_ENTITY).append(" is\nend entity;\n\n");
        vhdl.append("architecture doppio of ").append(TESTBENCH_ENTITY).append(" is\n");
        vhdl.append("    signal doppio_clk : std_logic := '0';\n");
        for (NvcConfig.ConfigPort port : config.ports()) {
            vhdl.append("    signal ").append(signalName(port)).append(" : ").append(vhdlType(port));
            if (port.direction() == NvcConfig.Direction.INPUT) {
                vhdl.append(port.type() == NvcConfig.VhdlType.STD_LOGIC ? " := '0'" : " := (others => '0')");
            }
            vhdl.append(";\n");
        }
        vhdl.append('\n');
        vhdl.append("begin\n");
        vhdl.append("    dut : entity work.").append(config.topEntity()).append("\n");
        vhdl.append("        port map (\n");
        vhdl.append("            ").append(config.clockPort()).append(" => doppio_clk");
        for (NvcConfig.ConfigPort port : config.ports()) {
            vhdl.append(",\n            ").append(port.name()).append(" => ").append(signalName(port));
        }
        vhdl.append("\n        );\n\n");
        appendDriverProcess(vhdl);
        vhdl.append("end architecture;\n");
        return vhdl.toString();
    }

    private void appendDriverProcess(StringBuilder vhdl) {
        vhdl.append("    driver : process\n");
        // One character longer than any expected word, so a longer word never matches.
        int wordSize = 1 + config.ports().stream()
                .mapToInt(port -> port.name().length()).reduce("finish".length(), Math::max);
        vhdl.append("        variable cmd : line;\n");
        vhdl.append("        variable word : string(1 to ").append(wordSize).append(");\n");
        vhdl.append("        variable word_len : natural;\n");
        vhdl.append("        variable name : string(1 to ").append(wordSize).append(");\n");
        vhdl.append("        variable name_len : natural;\n");
        vhdl.append("        variable ok : boolean;\n");
        // Pending writes (and the initial state) must settle before reads and edges.
        vhdl.append("        variable dirty : boolean := true;\n");
        vhdl.append("        variable cycle_start : time := 0 ns;\n");
        for (NvcConfig.ConfigPort port : config.ports()) {
            if (port.direction() == NvcConfig.Direction.INPUT) {
                vhdl.append("        variable doppio_v_").append(port.name())
                        .append(" : std_logic_vector(").append(port.width() - 1).append(" downto 0);\n");
            }
        }
        vhdl.append("""

                        procedure respond(message : string) is
                            variable response : line;
                        begin
                            write(response, message);
                            writeline(output, response);
                            flush(output);
                        end procedure;
                    begin
                        while not endfile(input) loop
                            readline(input, cmd);
                            sread(cmd, word, word_len);
                            if word(1 to word_len) = "read" then
                                sread(cmd, name, name_len);
                                if dirty then
                                    wait for 1 fs;
                                    dirty := false;
                                end if;
                                if false then
                                    null;
                """);
        for (NvcConfig.ConfigPort port : config.ports()) {
            vhdl.append("                elsif name(1 to name_len) = \"").append(port.name()).append("\" then\n");
            // to_bitvector reads each metavalue bit as '0' (and 'H' as '1').
            vhdl.append("                    respond(\"OK \" & to_hstring(to_bitvector(")
                    .append(asVector(port)).append(")));\n");
        }
        vhdl.append("""
                                else
                                    respond("ERR unknown port: " & name(1 to name_len));
                                end if;
                            elsif word(1 to word_len) = "write" then
                                sread(cmd, name, name_len);
                                if false then
                                    null;
                """);
        for (NvcConfig.ConfigPort port : config.ports()) {
            if (port.direction() != NvcConfig.Direction.INPUT) {
                continue;
            }
            String variable = "doppio_v_" + port.name();
            vhdl.append("                elsif name(1 to name_len) = \"").append(port.name()).append("\" then\n");
            // hread fails on bad digits, a wrong digit count, or a value too wide for the port.
            vhdl.append("                    hread(cmd, ").append(variable).append(", ok);\n");
            vhdl.append("                    if ok then\n");
            vhdl.append("                        ").append(signalName(port)).append(" <= ")
                    .append(fromVector(port, variable)).append(";\n");
            vhdl.append("                        dirty := true;\n");
            vhdl.append("                        respond(\"OK\");\n");
            vhdl.append("                    else\n");
            vhdl.append("                        respond(\"ERR invalid value for port: ").append(port.name()).append("\");\n");
            vhdl.append("                    end if;\n");
        }
        vhdl.append("""
                                else
                                    respond("ERR unknown or read-only port: " & name(1 to name_len));
                                end if;
                            elsif word(1 to word_len) = "step" then
                                -- Rising edge 1 ns into the cycle, falling edge 1 ns later.
                                if now < cycle_start + 1 ns then
                                    wait for cycle_start + 1 ns - now;
                                elsif dirty then
                                    wait for 1 fs;
                                end if;
                                doppio_clk <= '1';
                                wait for 1 ns;
                                doppio_clk <= '0';
                                wait for 1 ns;
                                cycle_start := now;
                                dirty := false;
                                respond("OK");
                            elsif word(1 to word_len) = "finish" then
                                respond("OK");
                                -- Nothing else is scheduled, so the simulation ends here.
                                wait;
                            else
                                respond("ERR unknown command: " & word(1 to word_len));
                            end if;
                        end loop;
                        wait;
                    end process;
                """);
    }
}
