package com.xebyte.offline;

import com.xebyte.core.TemplatePrototype;
import org.junit.Test;

import static org.junit.Assert.*;

/** Offline tests for {@link TemplatePrototype}. */
public class TemplatePrototypeTest {
    @Test public void plainPrototypeNeedsNoMasking() {
        assertNull(TemplatePrototype.mask("int f(char *a, int b)"));
    }

    @Test public void templateWithoutCommaNeedsNoMasking() {
        assertNull(TemplatePrototype.mask("Box<int> * Make::get(Box<char> *a, int b)"));
    }

    @Test public void templateArgumentsInTheNameAreMasked() {
        TemplatePrototype t = TemplatePrototype.mask("void Foo<int, char>::Bar(int x)");
        assertNotNull(t);
        assertEquals("void __TPL_NAME__(int x)", t.masked());
        assertEquals("Bar", t.functionName());
        assertTrue(t.params().isEmpty());
    }

    @Test public void templateClassNameKeepsItsOwnArguments() {
        TemplatePrototype t = TemplatePrototype.mask("void Foo::Bar<int, char>(int x)");
        assertNotNull(t);
        assertEquals("Bar<int, char>", t.functionName());
    }

    @Test public void parameterTypeWithCommaIsReplacedAndRecorded() {
        TemplatePrototype t = TemplatePrototype.mask("int f(int a, Map<int, char> *m, char *s)");
        assertNotNull(t);
        assertEquals("int f(int a, int __tpl1, char *s)", t.masked());
        assertNull(t.functionName());
        assertEquals(1, t.params().size());
        assertEquals(new TemplatePrototype.MaskedParam(1, "Map<int, char> *", "m"), t.params().get(0));
    }

    @Test public void unnamedAndNestedParameters() {
        TemplatePrototype t = TemplatePrototype.mask("void f(Map<int, Vec<char, int>>, Pair<a,b> p)");
        assertNotNull(t);
        assertEquals("void f(int __tpl0, int __tpl1)", t.masked());
        assertEquals(new TemplatePrototype.MaskedParam(0, "Map<int, Vec<char, int>>", null), t.params().get(0));
        assertEquals(new TemplatePrototype.MaskedParam(1, "Pair<a,b>", "p"), t.params().get(1));
    }

    @Test public void trailingQualifierIsNotTakenForTheName() {
        TemplatePrototype t = TemplatePrototype.mask("void f(Pair<a,b> *const)");
        assertNotNull(t);
        assertNull(t.params().get(0).name());
    }

    @Test public void operatorSymbolsAreNotTemplateBrackets() {
        TemplatePrototype t = TemplatePrototype.mask("bool Foo<int, char>::operator<(int x)");
        assertNotNull(t);
        assertEquals("bool __TPL_NAME__(int x)", t.masked());
        assertEquals("operator<", t.functionName());
    }
}
