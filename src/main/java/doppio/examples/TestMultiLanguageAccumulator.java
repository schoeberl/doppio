package doppio.examples;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import doppio.InPort;
import doppio.OutPort;
import doppio.Sim;
import doppio.backend.arcilator.ArcilatorBackend;
import doppio.backend.arcilator.ArcilatorConfig;
import doppio.backend.nvc.NvcBackend;
import doppio.backend.nvc.NvcConfig;
import doppio.backend.verilator.VerilatorBackend;
import doppio.backend.verilator.VerilatorConfig;

public final class TestMultiLanguageAccumulator {
    private TestMultiLanguageAccumulator() {
    }

    record AccumulatorPorts(String reset, String enable, String input, String output) {
    }

    private record Design(String language, String simulator, Runnable test) {
    }

    private static final AccumulatorPorts VERILOG_PORTS = new AccumulatorPorts("rst", "en", "in", "out");
    private static final AccumulatorPorts MLIR_PORTS = new AccumulatorPorts("reset", "en", "in", "out");
    private static final AccumulatorPorts VHDL_PORTS = new AccumulatorPorts("rst", "en", "din", "dout");

    public static void main(String[] args) {
        List<Design> designs = List.of(
                new Design("Verilog", "Verilator", TestMultiLanguageAccumulator::runVerilog),
                new Design("MLIR", "Arcilator", TestMultiLanguageAccumulator::runMlir),
                new Design("VHDL", "NVC", TestMultiLanguageAccumulator::runVhdl));

        List<String> failures = new ArrayList<>();
        for (Design design : designs) {
            String name = design.language() + " on " + design.simulator();
            try {
                design.test().run();
                System.out.println("PASS " + name);
            } catch (RuntimeException | AssertionError e) {
                System.out.println("FAIL " + name + ": " + describe(e));
                failures.add(name);
            }
        }

        if (!failures.isEmpty()) {
            System.out.println("FAILED TestMultiLanguageAccumulator: " + String.join(", ", failures));
            System.exit(1);
        }
        System.out.println("PASS TestMultiLanguageAccumulator");
    }

    private static String describe(Throwable failure) {
        StringBuilder message = new StringBuilder(String.valueOf(failure.getMessage()));
        for (Throwable cause = failure.getCause(); cause != null; cause = cause.getCause()) {
            message.append(" (caused by: ").append(cause.getMessage()).append(')');
        }
        return message.toString();
    }

    private static void runVerilog() {
        VerilatorConfig config = new VerilatorConfig(
                Path.of("src/verilog/accumulator.v"),
                "accumulator",
                List.of(Path.of("src/verilog")),
                Path.of("build/doppio-multi-language/verilog"),
                false,
                "clk",
                List.of(
                        VerilatorConfig.input("rst", 1),
                        VerilatorConfig.input("en", 1),
                        VerilatorConfig.input("in", 8),
                        VerilatorConfig.output("out", 8)));
        try (VerilatorBackend backend = new VerilatorBackend(config)) {
            testAccumulator(new Sim(backend), VERILOG_PORTS);
        }
    }

    private static void runMlir() {
        // Arcilator discovers the ports and widths from the MLIR model.
        ArcilatorConfig config = new ArcilatorConfig(
                Path.of("src/mlir/Accumulator.mlir"),
                Path.of("build/doppio-multi-language/mlir"),
                List.of());
        try (ArcilatorBackend backend = new ArcilatorBackend(config)) {
            testAccumulator(new Sim(backend), MLIR_PORTS);
        }
    }

    private static void runVhdl() {
        NvcConfig config = new NvcConfig(
                List.of(Path.of("src/vhdl/accumulator.vhd")),
                "accumulator",
                Path.of("build/doppio-multi-language/vhdl"),
                false,
                "clk",
                List.of(
                        NvcConfig.input("rst"),
                        NvcConfig.input("en"),
                        NvcConfig.input("din", 8),
                        NvcConfig.output("dout", 8, NvcConfig.VhdlType.UNSIGNED)));
        try (NvcBackend backend = new NvcBackend(config)) {
            testAccumulator(new Sim(backend), VHDL_PORTS);
        }
    }

    // Every design runs on this test
    static void testAccumulator(Sim dut, AccumulatorPorts names) {
        dut.run(sim -> {
            InPort reset = sim.inPort(names.reset());
            InPort en = sim.inPort(names.enable());
            InPort in = sim.inPort(names.input());
            OutPort out = sim.outPort(names.output());

            reset.set(1);
            en.set(0);
            in.set(0);
            sim.step();
            sim.expect(out.asLong() == 0, "reset should clear accumulator");

            reset.set(0);
            sim.step();

            en.set(1);
            in.set(1);
            sim.step();
            sim.expect(out.asLong() == 1, "accumulator should include first input");

            in.set(2);
            sim.step();
            sim.expect(out.asLong() == 3, "accumulator should include second input");

            in.set(3);
            sim.step();
            sim.expect(out.asLong() == 6, "accumulator should include third input");

            en.set(0);
            in.set(7);
            sim.step();
            sim.expect(out.asLong() == 6, "disabled accumulator should hold its value");

            en.set(1);
            in.set(0xff);
            sim.step();
            sim.expect(out.asLong() == 5, "accumulator should wrap at 8 bits");

            reset.set(1);
            sim.step();
            sim.expect(out.asLong() == 0, "reset should clear accumulator again");
        });
    }
}
