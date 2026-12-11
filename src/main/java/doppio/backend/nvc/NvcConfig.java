package doppio.backend.nvc;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

public record NvcConfig(
        List<Path> sourceFiles,
        String topEntity,
        Path buildDir,
        boolean traceEnabled,
        String clockPort,
        List<ConfigPort> ports,
        String nvcCommand) {

    public NvcConfig(Path sourceFile, String topEntity, List<ConfigPort> ports) {
        this(List.of(sourceFile), topEntity, defaultBuildDir(topEntity), false, "clk", ports, "nvc");
    }

    public NvcConfig(List<Path> sourceFiles, String topEntity, List<ConfigPort> ports) {
        this(sourceFiles, topEntity, defaultBuildDir(topEntity), false, "clk", ports, "nvc");
    }

    public NvcConfig(List<Path> sourceFiles, String topEntity, String clockPort, List<ConfigPort> ports) {
        this(sourceFiles, topEntity, defaultBuildDir(topEntity), false, clockPort, ports, "nvc");
    }

    public NvcConfig(
            List<Path> sourceFiles,
            String topEntity,
            Path buildDir,
            boolean traceEnabled,
            String clockPort,
            List<ConfigPort> ports) {
        this(sourceFiles, topEntity, buildDir, traceEnabled, clockPort, ports, "nvc");
    }

    public NvcConfig {
        Objects.requireNonNull(sourceFiles, "sourceFiles");
        Objects.requireNonNull(topEntity, "topEntity");
        Objects.requireNonNull(buildDir, "buildDir");
        Objects.requireNonNull(clockPort, "clockPort");
        Objects.requireNonNull(ports, "ports");
        Objects.requireNonNull(nvcCommand, "nvcCommand");
        sourceFiles = List.copyOf(sourceFiles);
        ports = List.copyOf(ports);
        if (sourceFiles.isEmpty()) {
            throw new IllegalArgumentException("NvcConfig must include at least one VHDL source file");
        }
    }

    private static Path defaultBuildDir(String topEntity) {
        Objects.requireNonNull(topEntity, "topEntity");
        String name = topEntity.replaceAll("[^A-Za-z0-9._-]", "_");
        if (name.isEmpty() || name.equals(".") || name.equals("..")) {
            name = "model";
        }
        return Path.of("build", "doppio-nvc", name);
    }

    /** A std_logic input. */
    public static InPort input(String name) {
        return new InPort(name, 1, VhdlType.STD_LOGIC);
    }

    /** A std_logic_vector(width - 1 downto 0) input. */
    public static InPort input(String name, int width) {
        return new InPort(name, width, VhdlType.STD_LOGIC_VECTOR);
    }

    public static InPort input(String name, int width, VhdlType type) {
        return new InPort(name, width, type);
    }

    /** A std_logic output. */
    public static OutPort output(String name) {
        return new OutPort(name, 1, VhdlType.STD_LOGIC);
    }

    /** A std_logic_vector(width - 1 downto 0) output. */
    public static OutPort output(String name, int width) {
        return new OutPort(name, width, VhdlType.STD_LOGIC_VECTOR);
    }

    public static OutPort output(String name, int width, VhdlType type) {
        return new OutPort(name, width, type);
    }

    public Path traceFile() {
        return buildDir.toAbsolutePath().normalize().resolve("waveform.vcd");
    }

    public enum Direction {
        INPUT,
        OUTPUT
    }

    /**
     * VHDL port types the generated testbench can drive and observe. Vector
     * types are declared (width - 1 downto 0). SIGNED values are exchanged as
     * their raw unsigned bit pattern, like every Doppio port.
     */
    public enum VhdlType {
        STD_LOGIC("std_logic"),
        STD_LOGIC_VECTOR("std_logic_vector"),
        UNSIGNED("unsigned"),
        SIGNED("signed");

        private final String vhdlName;

        VhdlType(String vhdlName) {
            this.vhdlName = vhdlName;
        }

        public String vhdlName() {
            return vhdlName;
        }
    }

    public interface ConfigPort {
        String name();

        Direction direction();

        int width();

        VhdlType type();
    }

    public record InPort(String name, int width, VhdlType type) implements ConfigPort {
        public InPort {
            validate(name, width, type);
        }

        @Override
        public Direction direction() {
            return Direction.INPUT;
        }
    }

    public record OutPort(String name, int width, VhdlType type) implements ConfigPort {
        public OutPort {
            validate(name, width, type);
        }

        @Override
        public Direction direction() {
            return Direction.OUTPUT;
        }
    }

    private static void validate(String name, int width, VhdlType type) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
        if (width <= 0) {
            throw new IllegalArgumentException("port width must be positive");
        }
        if (type == VhdlType.STD_LOGIC && width != 1) {
            throw new IllegalArgumentException("std_logic port must have width 1: " + name);
        }
    }
}
