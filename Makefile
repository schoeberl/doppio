.PHONY: compile examples test ports fifo-ports-java accumulator-wrapper-java tinyalu-wrapper-java slides-pdf pdf tinyalu fifo accumulator-interface wide multi-language

compile:
	sbt compile

examples:
	sbt "runMain doppio.examples.RunExamples"
	sbt "runMain doppio.examples.TestAccumulator"
	sbt "runMain doppio.examples.TestAccumulatorWithInterface"
	sbt "runMain doppio.examples.TestAccumulatorScalaBinding"
	sbt "runMain doppio.examples.TestTinyAlu"
	sbt "runMain doppio.examples.TestConcurrentFifo"
	sbt "runMain doppio.examples.TestWideRegister"

test: compile examples
	sbt test

ports:
	scripts/extract_verilog_ports.py src/verilog/accumulator.v
	scripts/extract_verilog_ports.py src/verilog/simple_fifo.v
	scripts/extract_verilog_ports.py src/verilog/tinyalu.sv

fifo-ports-java:
	scripts/extract_verilog_ports.py src/verilog/simple_fifo.v --format java-config --exclude clk

accumulator-wrapper-java:
	scripts/extract_verilog_ports.py src/verilog/accumulator.v --format java-wrapper --exclude clk --class-name AccumulatorInterface

tinyalu-wrapper-java:
	scripts/extract_verilog_ports.py src/verilog/tinyalu.sv --format java-wrapper --exclude clk --class-name TinyAluInterface

slides-pdf:
	marp --allow-local-files --pdf orconf-doppio-slides.md -o orconf-doppio-slides.pdf

pdf: slides-pdf

tinyalu:
	sbt "runMain doppio.examples.TestTinyAlu"

fifo:
	sbt "runMain doppio.examples.TestConcurrentFifo"

accumulator-interface:
	sbt "runMain doppio.examples.TestAccumulatorWithInterface"

accumulator-scala:
	sbt "runMain doppio.examples.TestAccumulatorScalaBinding"

wide:
	sbt "runMain doppio.examples.TestWideRegister"

multi-language:
	sbt "runMain doppio.examples.TestMultiLanguageAccumulator"
