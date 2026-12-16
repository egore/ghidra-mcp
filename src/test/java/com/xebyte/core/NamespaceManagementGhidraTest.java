package com.xebyte.core;

import com.xebyte.headless.DirectThreadingStrategy;
import com.xebyte.headless.HeadlessProgramProvider;
import ghidra.GhidraApplicationLayout;
import ghidra.framework.Application;
import ghidra.framework.ApplicationConfiguration;
import ghidra.program.database.ProgramBuilder;
import ghidra.program.database.ProgramDB;
import ghidra.program.model.listing.Function;
import ghidra.program.model.symbol.Namespace;
import ghidra.program.model.symbol.SourceType;
import ghidra.program.model.symbol.SymbolTable;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** Namespace listing, rename and delete against a real program, empty namespaces included. */
public class NamespaceManagementGhidraTest {
    private ProgramBuilder builder;
    private ProgramDB program;
    private SymbolTable symbols;
    private SymbolLabelService service;
    private ListingService listing;
    private Function function;

    @BeforeClass public static void initialize() throws Exception {
        String installDir = System.getenv("GHIDRA_INSTALL_DIR");
        assumeTrue("GHIDRA_INSTALL_DIR is required for real Ghidra tests", installDir != null && !installDir.isBlank());
        if (!Application.isInitialized()) {
            ApplicationConfiguration configuration = new ApplicationConfiguration();
            configuration.setInitializeLogging(false);
            Application.initializeApplication(new GhidraApplicationLayout(new File(installDir)), configuration);
        }
    }

    @Before public void setUp() throws Exception {
        builder = GhidraTestPrograms.builder("namespace-management", ProgramBuilder._X86, "windows");
        program = builder.getProgram();
        builder.createMemory(".text", "0x1000", 256);
        builder.setBytes("0x1000", "c3");
        builder.disassemble("0x1000", 1);
        function = builder.createFunction("0x1000");
        symbols = program.getSymbolTable();
        HeadlessProgramProvider provider = new HeadlessProgramProvider();
        provider.setCurrentProgram(program);
        provider.trackOpenProgram(program);
        DirectThreadingStrategy threading = new DirectThreadingStrategy();
        service = new SymbolLabelService(provider, threading);
        listing = new ListingService(provider, threading);

        int tx = program.startTransaction("fixture");
        try {
            Namespace global = program.getGlobalNamespace();
            symbols.createNameSpace(global, "Empty", SourceType.USER_DEFINED);
            Namespace outer = symbols.createNameSpace(global, "Outer", SourceType.USER_DEFINED);
            symbols.createNameSpace(outer, "Inner", SourceType.USER_DEFINED);
            symbols.createNameSpace(global, "Full", SourceType.USER_DEFINED);
            Namespace other = symbols.createNameSpace(global, "Other", SourceType.USER_DEFINED);
            symbols.createNameSpace(other, "Inner", SourceType.USER_DEFINED);
            function.setParentNamespace(symbols.getNamespace("Full", global));
        } finally {
            program.endTransaction(tx, true);
        }
    }

    @After public void tearDown() { builder.dispose(); }

    private static void ok(Response response) { assertTrue(response.toJson(), response instanceof Response.Ok); }

    private static void err(Response response, String... needles) {
        assertTrue(response.toJson(), response instanceof Response.Err);
        for (String needle : needles) assertTrue(response.toJson(), response.toJson().contains(needle));
    }

    private boolean exists(String path) {
        Namespace current = program.getGlobalNamespace();
        for (String part : path.split("::")) {
            current = symbols.getNamespace(part, current);
            if (current == null) return false;
        }
        return true;
    }

    private Response list() { return listing.listProgramItems("namespaces", 0, 100, program); }

    @Test public void listingIncludesEmptyNamespacesQualifiedAndFlagsThem() {
        String json = list().toJson();
        assertTrue(json, json.contains("{\"name\":\"Empty\",\"type\":\"namespace\",\"empty\":true}"));
        assertTrue(json, json.contains("{\"name\":\"Outer::Inner\",\"type\":\"namespace\",\"empty\":true}"));
        assertTrue(json, json.contains("{\"name\":\"Other::Inner\",\"type\":\"namespace\",\"empty\":true}"));
        assertTrue(json, json.contains("{\"name\":\"Outer\",\"type\":\"namespace\",\"empty\":false}"));
        assertTrue(json, json.contains("{\"name\":\"Full\",\"type\":\"namespace\",\"empty\":false}"));
    }

    @Test public void deleteRemovesAnEmptyNamespaceByQualifiedName() {
        ok(service.deleteNamespace("Outer::Inner", List.of(), program));
        assertFalse(exists("Outer::Inner"));
        assertTrue(exists("Other::Inner"));
        assertTrue(exists("Outer"));
    }

    @Test public void deleteRefusesANamespaceHoldingAFunctionAndKeepsTheFunction() {
        err(service.deleteNamespace("Full", List.of(), program), "not empty", "FUN_00001000");
        assertTrue(exists("Full"));
        assertNotNull(program.getFunctionManager().getFunctionAt(builder.addr("0x1000")));
    }

    @Test public void deleteRefusesANamespaceHoldingAChildNamespace() {
        err(service.deleteNamespace("Outer", List.of(), program), "not empty", "Inner");
        assertTrue(exists("Outer::Inner"));
    }

    @Test public void deleteRefusesAnAmbiguousBareName() {
        err(service.deleteNamespace("Inner", List.of(), program), "Ambiguous");
        assertTrue(exists("Outer::Inner"));
        assertTrue(exists("Other::Inner"));
    }

    @Test public void deleteReportsAMissingNamespaceWithAHint() {
        err(service.deleteNamespace("Nope", List.of(), program), "not found", "list_program_items");
    }

    @Test public void deleteRefusesAFunctionName() {
        err(service.deleteNamespace("Full::FUN_00001000", List.of(), program), "not found");
        assertNotNull(program.getFunctionManager().getFunctionAt(builder.addr("0x1000")));
    }

    @Test public void batchDeleteIsAtomicAndOrdersChildBeforeParent() {
        ok(service.deleteNamespace("", List.of(Map.of("name", "Outer::Inner"), Map.of("name", "Outer")), program));
        assertFalse(exists("Outer"));
        err(service.deleteNamespace("", List.of(Map.of("name", "Empty"), Map.of("name", "Full")), program), "Item 1");
        assertTrue("a refused item rolls back the whole batch", exists("Empty"));
    }

    @Test public void autoRenameOfANamespaceNameRoutesToTheNamespaceNotAGlobal() {
        ok(service.renameSymbol("Empty", "Renamed", "auto", "", program, null));
        assertFalse(exists("Empty"));
        assertTrue(exists("Renamed"));
        ok(service.renameSymbol("Outer::Inner", "Core", "", "", program, null));
        assertTrue(exists("Outer::Core"));
    }

    @Test public void renameRejectsAQualifiedNewNameInsteadOfMintingASymbolNamedWithColons() {
        err(service.renameSymbol("Outer::Inner", "Other::Inner2", "namespace", "", program, null), "bare name");
        assertTrue(exists("Outer::Inner"));
        assertFalse(exists("Other::Inner2"));
    }

    @Test public void renameFindsEmptyAndPopulatedNamespacesByBareName() {
        ok(service.renameSymbol("Empty", "Gone", "namespace", "", program, null));
        ok(service.renameSymbol("Full", "Busy", "namespace", "", program, null));
        assertEquals("Busy::FUN_00001000", function.getSymbol().getName(true));
    }

    @Test public void renameToTheSameNameIsAnIdempotentNoOp() {
        ok(service.renameSymbol("Empty", "Empty", "namespace", "", program, null));
        assertTrue(exists("Empty"));
    }

    @Test public void kindGlobalPointsAtKindNamespaceForANamespaceName() {
        err(service.renameSymbol("Empty", "Renamed", "global", "", program, null), "not a global variable");
        assertTrue(exists("Empty"));
    }
}
