package com.changescope

import com.changescope.analysis.Graphify
import com.changescope.analysis.Impact
import com.changescope.domain.EdgeType
import com.changescope.domain.Lang
import com.changescope.domain.Method
import com.changescope.domain.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JvmGoTest {
    private val java = mapOf(
        "src/main/java/com/acme/Main.java" to """
package com.acme;

import com.acme.util.Prices;

public class Main {
    public static void main(String[] args) {
        System.out.println(total(2));
    }

    static int total(int n) {
        return Prices.withTax(n) + Helper.fee(); // Helper is in the same package
    }
}
""".trimIndent(),
        "src/main/java/com/acme/Helper.java" to """
package com.acme;

class Helper {
    static int fee() { return 1; }
}
""".trimIndent(),
        "src/main/java/com/acme/util/Prices.java" to """
package com.acme.util;

public final class Prices {
    private Prices() {}

    public static int withTax(int n) throws IllegalStateException {
        String s = "withTax(not a call)";
        return n * 2;
    }
}
""".trimIndent(),
        "src/test/java/com/acme/util/PricesTest.java" to """
package com.acme.util;

import org.junit.jupiter.api.Test;

class PricesTest {
    @Test
    void doublesThePrice() {
        assert Prices.withTax(2) == 4;
    }
}
""".trimIndent()
    )
    private val kotlin = mapOf(
        "app/src/main/kotlin/a/App.kt" to """
package a

import a.data.load

fun main() = println(Service().run())

class Service {
    fun run(): Int = helper() + load()
    private fun helper() = 1
}
""".trimIndent(),
        "app/src/main/kotlin/a/data/Repo.kt" to """
package a.data

fun load(): Int {
    return 2
}
""".trimIndent(),
        "app/src/test/kotlin/a/ServiceTest.kt" to """
package a

import org.junit.Test

class ServiceTest {
    @Test fun runs() { Service().run() }
}
""".trimIndent()
    )
    private val go = mapOf(
        "cmd/api/main.go" to """
package main

import (
	"fmt"
	"example.com/shop/internal/pricing"
)

func main() {
	fmt.Println(pricing.Total(2))
}
""".trimIndent(),
        "internal/pricing/pricing.go" to """
package pricing

func Total(n int) int { return withTax(n) }
""".trimIndent(),
        "internal/pricing/tax.go" to """
package pricing

const raw = `func notReal() {}`

func withTax(n int) int { return n * 2 }

type Cart struct{}

func (c *Cart) Sum() int { return Total(1) }
""".trimIndent(),
        "internal/pricing/pricing_test.go" to """
package pricing

import "testing"

func TestTotal(t *testing.T) {
	if Total(2) != 4 { t.Fail() }
}
""".trimIndent()
    )

    private fun calls(files: Map<String, String>, extras: Map<String, String> = emptyMap()) =
        Graphify.build("acme/x", Snapshot("h", files, 0, extras)).let { g -> g to g.edges.filter { it.type == EdgeType.CALL }.map { it.src.substringAfterLast('/') to it.dst.substringAfterLast('/') }.toSet() }

    @Test fun javaMethodsImportsAndTests() {
        val (g, e) = calls(java)
        assertEquals(Lang.JAVA, g.modules.getValue("src/main/java/com/acme/Main.java").lang)
        assertEquals(setOf("Prices.Prices", "Prices.withTax"), g.modules.getValue("src/main/java/com/acme/util/Prices.java").functions.map { it.qualName }.toSet())
        assertTrue(e.toString(), ("Main.java::Main.main" to "Main.java::Main.total") in e)
        assertTrue(e.toString(), ("Main.java::Main.total" to "Prices.java::Prices.withTax") in e)
        assertTrue("same-package class without import: $e", ("Main.java::Main.total" to "Helper.java::Helper.fee") in e)
        assertTrue(g.testLinks.getValue("src/test/java/com/acme/util/PricesTest.java::PricesTest.doublesThePrice").contains("src/main/java/com/acme/util/Prices.java::Prices.withTax"))
        assertTrue(Graphify.moduleId("src/main/java/com/acme/Main.java") in g.entries)
    }

    @Test fun kotlinFunctionsExpressionBodiesAndImports() {
        val (g, e) = calls(kotlin)
        assertEquals(setOf("main", "Service.run", "Service.helper"), g.modules.getValue("app/src/main/kotlin/a/App.kt").functions.map { it.qualName }.toSet())
        assertTrue(e.toString(), ("App.kt::Service.run" to "App.kt::Service.helper") in e)
        assertTrue(e.toString(), ("App.kt::Service.run" to "Repo.kt::load") in e)
        assertEquals(1, g.tests.size)
    }

    @Test fun goPackagesAreDirectories() {
        val (g, e) = calls(go, mapOf("go.mod" to "module example.com/shop\n\ngo 1.22\n"))
        assertTrue(e.toString(), ("main.go::main" to "pricing.go::Total") in e)
        assertTrue("same package, other file: $e", ("pricing.go::Total" to "tax.go::withTax") in e)
        assertTrue(e.toString(), ("tax.go::Cart.Sum" to "pricing.go::Total") in e)
        assertTrue("raw strings are masked", g.modules.getValue("internal/pricing/tax.go").functions.none { it.qualName == "notReal" })
        assertEquals(listOf("TestTotal"), g.tests.map { it.name })
        val changed = go + ("internal/pricing/tax.go" to go.getValue("internal/pricing/tax.go").replace("n * 2", "n * 3"))
        val r = Impact.analyze(g, Graphify.build("acme/x", Snapshot("t", changed, 0, mapOf("go.mod" to "module example.com/shop\n"))), Method.COMBINED)
        assertTrue(r.affectedIds.toString(), "cmd/api/main.go::main" in r.affectedIds)
        assertEquals("internal/pricing/pricing_test.go::TestTotal", r.ranking.first().test.id)
    }
}
