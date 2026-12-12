package doppio.examples;

import java.nio.file.Path;
import java.util.List;
import doppio.InPort;
import doppio.OutPort;
import doppio.Sim;
import doppio.backend.nvc.NvcBackend;
import doppio.backend.nvc.NvcConfig;

public final class TestNVCAccumulator {
    private TestNVCAccumulator() {
    }

    public static void main(String[] args) {
        NvcConfig config = new NvcConfig(
                Path.of("src/vhdl/accumulator.vhd"),
                "accumulator",
                List.of(NvcConfig.input("rst"),
                        NvcConfig.input("en"),
                        NvcConfig.input("din", 8),
                        NvcConfig.output("dout", 8, NvcConfig.VhdlType.UNSIGNED)));

        try (NvcBackend backend = new NvcBackend(config)) {
            testAccumulator(new Sim(backend));
            System.out.println("PASS TestNVCAccumulator");
        }
    }

    private static void testAccumulator(Sim dut) {
        dut.run(sim -> {
            InPort rst = sim.inPort("rst");
            InPort en = sim.inPort("en");
            InPort din = sim.inPort("din");
            OutPort dout = sim.outPort("dout");

            rst.set(1);
            en.set(0);
            din.set(0);
            sim.step();
            sim.expect(dout.asLong() == 0, "reset should clear accumulator");

            rst.set(0);
            sim.step();

            en.set(1);
            din.set(1);
            sim.step();
            sim.expect(dout.asLong() == 1, "accumulator should include first input");

            din.set(2);
            sim.step();
            sim.expect(dout.asLong() == 3, "accumulator should include second input");

            din.set(3);
            sim.step();
            sim.expect(dout.asLong() == 6, "accumulator should include third input");

            en.set(0);
            din.set(7);
            sim.step();
            sim.expect(dout.asLong() == 6, "disabled accumulator should hold its value");

            din.set(0xff);
            en.set(1);
            sim.step();
            sim.expect(dout.asLong() == 5, "accumulator should wrap at 8 bits");

            rst.set(1);
            sim.step();
            sim.expect(dout.asLong() == 0, "reset should clear accumulator again");
        });
    }
}
