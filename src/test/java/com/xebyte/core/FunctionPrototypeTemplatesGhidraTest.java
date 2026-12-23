package com.xebyte.core;

import com.xebyte.headless.DirectThreadingStrategy;
import com.xebyte.headless.HeadlessProgramProvider;
import ghidra.program.database.ProgramBuilder;
import ghidra.program.database.ProgramDB;
import ghidra.program.model.data.DataTypeConflictHandler;
import ghidra.program.model.data.StructureDataType;
import ghidra.program.model.data.VoidDataType;
import ghidra.program.model.listing.Function;
import org.junit.*;

import static org.junit.Assert.*;

/** Template argument lists containing commas, which Ghidra's signature parser cannot split. */
public class FunctionPrototypeTemplatesGhidraTest {
    private ProgramBuilder builder;
    private ProgramDB program;
    private FunctionService service;
    private Function function;

    @BeforeClass public static void initialize() throws Exception { OverrideServiceGhidraTest.initialize(); }

    @Before public void setUp() throws Exception {
        builder = new ProgramBuilder("prototype-templates", ProgramBuilder._X86, "windows", this);
        program = builder.getProgram();
        builder.createMemory(".text", "0x1000", 0x100);
        builder.setBytes("0x1000", "c3");
        builder.disassemble("0x1000", 1);
        function = builder.createFunction("0x1000");
        builder.withTransaction(() -> {
            program.getDataTypeManager().resolve(VoidDataType.dataType, DataTypeConflictHandler.DEFAULT_HANDLER);
            program.getDataTypeManager().addDataType(
                new StructureDataType("Map<int, char>", 4), DataTypeConflictHandler.DEFAULT_HANDLER);
        });
        HeadlessProgramProvider provider = new HeadlessProgramProvider();
        provider.setCurrentProgram(program);
        provider.trackOpenProgram(program);
        service = new FunctionService(provider, new DirectThreadingStrategy());
    }

    @After public void tearDown() { builder.dispose(); }

    private Response set(String prototype) {
        return service.setFunctionPrototypeEndpoint(function, prototype, "", program);
    }

    @Test public void templateArgumentsInTheFunctionNameParse() {
        Response response = set("void Map<int, char>::Insert(int key)");
        assertTrue(response.toJson(), response instanceof Response.Ok);
        assertEquals("key", function.getParameter(0).getName());
    }

    @Test public void templateTypedParameterWithCommaParses() {
        Response response = set("int Lookup(Map<int, char> *map, int key)");
        assertTrue(response.toJson(), response instanceof Response.Ok);
        assertEquals("map", function.getParameter(0).getName());
        assertEquals("Map<int, char> *", function.getParameter(0).getDataType().getName());
        assertEquals("key", function.getParameter(1).getName());
        assertEquals("int", function.getParameter(1).getDataType().getName());
    }

    @Test public void nameAndParameterTogether() {
        Response response = set("void Map<int, char>::Clear(Map<int, char> *self)");
        assertTrue(response.toJson(), response instanceof Response.Ok);
        assertEquals("Map<int, char> *", function.getParameter(0).getDataType().getName());
    }

    @Test public void unknownTemplateTypeStillFailsNamingTheType() {
        Response response = set("void f(Nope<int, char> *p)");
        assertTrue(response.toJson(), response instanceof Response.Err);
        assertTrue(response.toJson(), response.toJson().contains("Nope<int, char>"));
    }
}
