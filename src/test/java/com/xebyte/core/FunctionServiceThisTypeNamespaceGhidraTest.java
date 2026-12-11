package com.xebyte.core;

import com.xebyte.headless.DirectThreadingStrategy;
import com.xebyte.headless.HeadlessProgramProvider;
import ghidra.program.database.ProgramBuilder;
import ghidra.program.database.ProgramDB;
import ghidra.program.model.data.CategoryPath;
import ghidra.program.model.data.StructureDataType;
import ghidra.program.model.data.UnsignedIntegerDataType;
import ghidra.program.model.listing.Function;
import ghidra.program.model.symbol.Namespace;
import ghidra.program.model.symbol.SourceType;
import ghidra.program.model.symbol.SymbolTable;
import org.junit.*;

import static org.junit.Assert.*;

/**
 * set_function_this_type must put a member into the class namespace that mirrors the struct's
 * category, not into a new top-level class of the same name. Splitting one class across
 * {@code ddd::image::Codec} and {@code Codec} left half of its members unreachable by namespace.
 */
public class FunctionServiceThisTypeNamespaceGhidraTest {
    private ProgramBuilder builder;
    private ProgramDB program;
    private FunctionService service;
    private SymbolTable symbols;
    private Function first;
    private Function second;

    @BeforeClass public static void initialize() throws Exception { OverrideServiceGhidraTest.initialize(); }

    @Before public void setUp() throws Exception {
        builder = new ProgramBuilder("this-type-namespace", ProgramBuilder._X86, "windows", this);
        program = builder.getProgram();
        symbols = program.getSymbolTable();
        builder.createMemory(".text", "0x1000", 256);
        builder.setBytes("0x1000", "c3");
        builder.setBytes("0x1010", "c3");
        builder.disassemble("0x1000", 1);
        builder.disassemble("0x1010", 1);
        builder.createFunction("0x1000");
        builder.createFunction("0x1010");
        first = program.getFunctionManager().getFunctionAt(builder.addr("0x1000"));
        second = program.getFunctionManager().getFunctionAt(builder.addr("0x1010"));
        write(() -> {
            for (Function f : new Function[] {first, second}) {
                f.setCallingConvention("__thiscall");
            }
            struct("/ddd/image", "Codec");
            struct("/Misc", "Widget");
        });
        HeadlessProgramProvider provider = new HeadlessProgramProvider();
        provider.setCurrentProgram(program);
        provider.trackOpenProgram(program);
        service = new FunctionService(provider, new DirectThreadingStrategy());
    }

    @After public void tearDown() { builder.dispose(); }

    private interface Edit { void run() throws Exception; }

    private void write(Edit edit) throws Exception {
        new DirectThreadingStrategy().executeWrite(program, "Set up", () -> {
            edit.run();
            return null;
        });
    }

    private void struct(String category, String name) {
        StructureDataType type = new StructureDataType(new CategoryPath(category), name, 8);
        type.replaceAtOffset(0, UnsignedIntegerDataType.dataType, 4, "field", null);
        program.getDataTypeManager().resolve(type, null);
    }

    private Namespace classAt(Namespace parent, String name) throws Exception {
        Namespace existing = symbols.getNamespace(name, parent);
        return existing != null ? existing : symbols.createClass(parent, name, SourceType.USER_DEFINED);
    }

    private Namespace namespaceAt(Namespace parent, String name) throws Exception {
        Namespace existing = symbols.getNamespace(name, parent);
        return existing != null ? existing : symbols.createNameSpace(parent, name, SourceType.USER_DEFINED);
    }

    private Namespace nestedCodec() throws Exception {
        Namespace image = namespaceAt(namespaceAt(program.getGlobalNamespace(), "ddd"), "image");
        return classAt(image, "Codec");
    }

    private static void ok(Response response) { assertTrue(response.toJson(), response instanceof Response.Ok); }

    @Test public void existingNestedClassIsReusedInsteadOfCreatingATopLevelOne() throws Exception {
        write(() -> first.getSymbol().setNamespace(nestedCodec()));

        Response response = service.setFunctionThisType(second, "Codec *", program);

        ok(response);
        assertEquals("ddd::image::Codec", second.getParentNamespace().getName(true));
        assertNull("no top-level Codec may be created", symbols.getNamespace("Codec", program.getGlobalNamespace()));
        assertTrue(response.toJson(), response.toJson().contains("ddd::image::Codec"));
    }

    @Test public void memberOfAStrayTopLevelClassIsMovedToTheCategoryNamespace() throws Exception {
        write(() -> {
            nestedCodec();
            second.getSymbol().setNamespace(classAt(program.getGlobalNamespace(), "Codec"));
        });

        ok(service.setFunctionThisType(second, "Codec *", program));

        assertEquals("ddd::image::Codec", second.getParentNamespace().getName(true));
    }

    @Test public void alreadyPlacedFunctionIsConfirmedNotMoved() throws Exception {
        write(() -> second.getSymbol().setNamespace(nestedCodec()));

        Response response = service.setFunctionThisType(second, "Codec *", program);

        ok(response);
        assertTrue(response.toJson(), response.toJson().contains("Confirmed"));
        assertEquals("ddd::image::Codec", second.getParentNamespace().getName(true));
    }

    @Test public void noExistingNamespaceCreatesATopLevelClassAndSaysSo() throws Exception {
        Response response = service.setFunctionThisType(second, "Codec *", program);

        ok(response);
        assertEquals("Codec", second.getParentNamespace().getName(true));
        assertTrue(response.toJson(), response.toJson().contains("top-level class was created"));
    }

    @Test public void qualifiedThisTypeNamesTheNamespaceAndCreatesMissingParts() throws Exception {
        ok(service.setFunctionThisType(second, "other::space::Codec *", program));

        assertEquals("other::space::Codec", second.getParentNamespace().getName(true));
        assertTrue(second.getParentNamespace() instanceof ghidra.program.model.listing.GhidraClass);
    }

    @Test public void plainNamespaceMatchingTheCategoryIsConvertedToAClass() throws Exception {
        write(() -> {
            Namespace image = namespaceAt(namespaceAt(program.getGlobalNamespace(), "ddd"), "image");
            namespaceAt(image, "Codec");
        });

        ok(service.setFunctionThisType(second, "Codec *", program));

        assertEquals("ddd::image::Codec", second.getParentNamespace().getName(true));
        assertTrue(second.getParentNamespace() instanceof ghidra.program.model.listing.GhidraClass);
    }

    @Test public void ambiguousNamespacesWithoutACategoryMatchAreRefusedNotGuessed() throws Exception {
        write(() -> {
            classAt(namespaceAt(program.getGlobalNamespace(), "a"), "Widget");
            classAt(namespaceAt(program.getGlobalNamespace(), "b"), "Widget");
        });

        Response response = service.setFunctionThisType(second, "Widget *", program);

        assertTrue(response.toJson(), response instanceof Response.Err);
        assertTrue(response.toJson(), response.toJson().contains("a::Widget"));
        assertTrue(response.toJson(), response.toJson().contains("b::Widget"));
        assertTrue("function must not be moved", second.getParentNamespace().isGlobal());

        ok(service.setFunctionThisType(second, "b::Widget *", program));
        assertEquals("b::Widget", second.getParentNamespace().getName(true));
    }

    @Test public void listClassMembersFlagsAClassSplitAcrossNamespaces() throws Exception {
        write(() -> {
            first.getSymbol().setNamespace(nestedCodec());
            second.getSymbol().setNamespace(classAt(program.getGlobalNamespace(), "Codec"));
        });

        String json = service.listClassMembers("Codec", 0, 0, program).toJson();
        assertTrue(json, json.contains("\"warning\""));
        assertTrue(json, json.contains("ddd::image::Codec"));

        String qualified = service.listClassMembers("ddd::image::Codec", 0, 0, program).toJson();
        assertFalse(qualified, qualified.contains("\"warning\""));
        assertTrue(qualified, qualified.contains("\"class_namespaces\":[\"ddd::image::Codec\"]"));
        assertTrue("the stray member is still listed, but only by its this type: " + qualified,
                qualified.contains("\"matched_by\":\"this_type\""));
    }
}
