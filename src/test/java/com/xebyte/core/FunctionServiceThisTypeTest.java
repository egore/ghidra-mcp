package com.xebyte.core;

import com.xebyte.offline.ProjectSource;
import junit.framework.TestCase;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertArrayEquals;

/**
 * Offline checks for {@code this} routing and pointer normalization helpers.
 *
 * <p>The source-text assertions below read through {@link ProjectSource} so
 * they neither depend on the working directory nor on how the checkout
 * materialised line endings — the failure mode that made two other tests look
 * broken to outside contributors (#447, #448).
 */
public class FunctionServiceThisTypeTest extends TestCase {

    private static String readFunctionServiceSource() throws IOException {
        return ProjectSource.readMainSource("core", "FunctionService.java");
    }

    public void testResolveThisPointerTypeReturnsNullWithoutDataTypeManager() {
        assertNull(FunctionService.resolveThisPointerType(null, "MyStruct"));
        assertNull(FunctionService.resolveThisPointerType(null, "  "));
        assertNull(FunctionService.resolveThisPointerType(null, ""));
    }

    public void testSplitQualifiedThisType() {
        assertArrayEquals(new String[] {"ddd::image::Codec", "Codec *"},
                FunctionService.splitQualifiedThisType("ddd::image::Codec *"));
        assertArrayEquals(new String[] {"a::B", "B"},
                FunctionService.splitQualifiedThisType("  a::B  "));
        assertArrayEquals(new String[] {"a::B", "B **"},
                FunctionService.splitQualifiedThisType("a::B **"));
        assertNull(FunctionService.splitQualifiedThisType("Codec *"));
        assertNull(FunctionService.splitQualifiedThisType("Codec"));
        assertNull(FunctionService.splitQualifiedThisType(null));
        assertNull(FunctionService.splitQualifiedThisType("::Codec"));
        assertNull(FunctionService.splitQualifiedThisType("a::"));
    }

    public void testSplitQualifiedThisTypeIgnoresSeparatorsInsideTemplateArguments() {
        assertNull(FunctionService.splitQualifiedThisType("ImageTmpl<ddd::image::RGBUB24> *"));
        assertArrayEquals(new String[] {"ns::ImageTmpl<a::B>", "ImageTmpl<a::B> *"},
                FunctionService.splitQualifiedThisType("ns::ImageTmpl<a::B> *"));
    }

    public void testCategoryQualifiedNameMirrorsTheCategoryPath() {
        assertEquals("ddd::image::Codec", FunctionService.categoryQualifiedName("/ddd/image", "Codec"));
        assertEquals("Codec", FunctionService.categoryQualifiedName("/", "Codec"));
        assertEquals("Codec", FunctionService.categoryQualifiedName("", "Codec"));
        assertEquals("Codec", FunctionService.categoryQualifiedName(null, "Codec"));
    }

    public void testSetFunctionThisTypeDoesNotLookTheClassUpOnlyAtTopLevel() throws IOException {
        String src = readFunctionServiceSource();
        Pattern block = Pattern.compile(
                "public Response setFunctionThisType\\([\\s\\S]*?\\n    \\}",
                Pattern.MULTILINE);
        Matcher m = block.matcher(src);
        assertTrue("setFunctionThisType body not found", m.find());
        String body = m.group();
        assertTrue(body.contains("resolveClassNamespace"));
        assertFalse("looking the class up by bare name in the global namespace split classes in two",
                body.contains("st.getNamespace(className, global)"));
    }

    public void testSetParameterTypeRoutesThisToSetFunctionThisType() throws IOException {
        String src = readFunctionServiceSource();
        Pattern block = Pattern.compile(
                "public Response setParameterTypeEndpoint\\([\\s\\S]*?\\n    \\}",
                Pattern.MULTILINE);
        Matcher m = block.matcher(src);
        assertTrue("setParameterTypeEndpoint body not found", m.find());
        String body = m.group();
        assertTrue(body.contains("\"this\".equals(parameterName)"));
        assertTrue(body.contains("setFunctionThisType"));
    }

    public void testSetDecompilerVariableTypeRoutesThis() throws IOException {
        String src = readFunctionServiceSource();
        Pattern block = Pattern.compile(
                "public Response setDecompilerVariableType\\([\\s\\S]*?\\n    \\}",
                Pattern.MULTILINE);
        Matcher m = block.matcher(src);
        assertTrue("setDecompilerVariableType body not found", m.find());
        String body = m.group();
        assertTrue(body.contains("\"this\".equals(variableName)"));
        assertTrue(body.contains("setFunctionThisType"));
    }

    public void testSetFunctionThisTypeUsesClassNamespaceAssociation() throws IOException {
        String src = readFunctionServiceSource();
        Pattern block = Pattern.compile(
                "public Response setFunctionThisType\\([\\s\\S]*?\\n    \\}",
                Pattern.MULTILINE);
        Matcher m = block.matcher(src);
        assertTrue("setFunctionThisType body not found", m.find());
        String body = m.group();
        // The auto-'this' is immutable; its type is derived from the function's parent Class
        // namespace (auto-storage). The proper implementation re-parents the function into a
        // GhidraClass rather than retyping the auto-parameter or using custom storage.
        assertTrue(body.contains("resolveClassNamespace"));
        assertTrue(body.contains("setNamespace"));
        Matcher helper = Pattern.compile(
                "static ClassPlacement resolveClassNamespace\\([\\s\\S]*?\\n    \\}",
                Pattern.MULTILINE).matcher(src);
        assertTrue("resolveClassNamespace body not found", helper.find());
        assertTrue(helper.group().contains("createClass"));
        assertTrue(src.contains("convertNamespaceToClass"));
        assertFalse("must not use custom variable storage", body.contains("setCustomVariableStorage"));
    }
}
