package com.changescope


// Test-only copies of the original demo repositories (kept for unit tests only).
data class Commit(val hash: String, val message: String, val author: String, val date: String, val files: Map<String, String>, val faults: Map<String, String> = emptyMap())
data class TestCase(val id: String, val covers: List<String>, val durationMs: Int)
data class FixtureRepo(val path: String, val defaultName: String, val description: String, val commits: List<Commit>, val tests: List<TestCase>,
    val coverageBaseline: String, val infraBroken: Map<String, String> = emptyMap()) {
    fun commit(hash: String) = commits.first { it.hash == hash }
}

/**
 * Approved demo repositories bundled with the app. Android cannot run Git or Python, so each
 * commit is a full snapshot of the Python sources. Faults are controlled faults for evaluation,
 * not real historical bugs.
 */
object DemoFixtures {
    val approved: List<FixtureRepo> by lazy { listOf(demoShop(), inventoryApi()) }

    fun byPath(path: String): FixtureRepo? = approved.firstOrNull { it.path == path }

    private fun next(prev: Commit, hash: String, message: String, author: String, date: String,
                     set: Map<String, String> = emptyMap(), remove: List<String> = emptyList(),
                     faults: Map<String, String> = emptyMap()) =
        Commit(hash, message, author, date, prev.files - remove.toSet() + set, faults)

    // ---------------------------------------------------------------- demo-shop

    private const val SHOP_CONFIG_1 = """CURRENCY = "INR"
TAX_RATE = 0.18
"""
    private const val SHOP_CONFIG_2 = """CURRENCY = "INR"
TAX_RATE = 0.20
"""
    private const val SHOP_PRICING_1 = """from shop.config import TAX_RATE


def tax(amount):
    return amount * TAX_RATE


def subtotal(items):
    return sum(item.price * item.qty for item in items)


def total(items):
    base = subtotal(items)
    return base + tax(base)


def legacy_discount(amount):
    return amount * 0.9
"""
    private const val SHOP_PRICING_2 = """from shop.config import TAX_RATE


def tax(amount):
    return round(amount * TAX_RATE, 2)


def subtotal(items):
    return sum(item.price * item.qty for item in items)


def total(items):
    base = subtotal(items)
    return base + tax(base)


def legacy_discount(amount):
    return amount * 0.9
"""
    private const val SHOP_PRICING_3 = """from shop.config import TAX_RATE

COUPONS = {"WELCOME10": 10, "FEST20": 20}


def tax(amount):
    return round(amount * TAX_RATE, 2)


def subtotal(items):
    return sum(item.price * item.qty for item in items)


def apply_coupon(amount, code):
    if code not in COUPONS:
        return amount
    return amount - amount * COUPONS[code] / 100


def total(items, code=None):
    base = subtotal(items)
    return apply_coupon(base + tax(base), code)
"""
    private const val SHOP_ORDERS_1 = """from shop.pricing import total
from shop.inventory import reserve


def checkout(cart):
    reserve(cart)
    return total(cart)


def receipt(cart):
    amount = checkout(cart)
    return fmt(amount)


def fmt(value):
    return "INR " + str(round(value, 2))
"""
    private const val SHOP_ORDERS_4 = """from shop.pricing import total
from shop.inventory import reserve


def checkout(cart):
    reserve(cart)
    return total(cart)


def receipt(cart):
    amount = checkout(cart)
    return print_pdf(fmt(amount))


def fmt(value):
    return "INR " + str(round(value, 2))
"""
    private const val SHOP_ORDERS_5 = """from shop.pricing import total
from shop.stock import reserve


def checkout(cart):
    reserve(cart)
    return total(cart)


def receipt(cart):
    amount = checkout(cart)
    return print_pdf(fmt(amount))


def fmt(value):
    return "INR " + str(round(value, 2))
"""
    private const val SHOP_INVENTORY_1 = """STOCK = {"SKU-1": 12, "SKU-2": 0}


def reserve(cart):
    for item in cart:
        if not check_stock(item):
            raise ValueError("out of stock: " + item.sku)


def check_stock(item):
    return STOCK.get(item.sku, 0) >= item.qty
"""
    private const val SHOP_STOCK_5 = """STOCK = {"SKU-1": 12, "SKU-2": 0}


def reserve(cart):
    for item in cart:
        if not check_stock(item):
            raise ValueError("out of stock: " + item.sku)


def check_stock(item):
    return STOCK.get(item.sku, 0) > item.qty
"""
    private const val SHOP_NOTIFY_1 = """import mailer
from shop.orders import receipt


def order_email(cart, address):
    body = receipt(cart)
    return mailer.send(address, body)
"""

    private fun demoShop(): FixtureRepo {
        val c1 = Commit(
            "a1b2c3d", "Initial shop: pricing, orders, inventory", "Asha R.", "2026-08-03",
            mapOf(
                "shop/config.py" to SHOP_CONFIG_1,
                "shop/pricing.py" to SHOP_PRICING_1,
                "shop/orders.py" to SHOP_ORDERS_1,
                "shop/inventory.py" to SHOP_INVENTORY_1,
                "shop/notify.py" to SHOP_NOTIFY_1
            )
        )
        val c2 = next(
            c1, "b7e4f10", "Raise tax rate to 20% and round tax", "Asha R.", "2026-08-11",
            set = mapOf("shop/config.py" to SHOP_CONFIG_2, "shop/pricing.py" to SHOP_PRICING_2),
            faults = mapOf(
                "tests/test_pricing.py::test_tax" to "AssertionError: tax(100) == 18.0, got 20.0",
                "tests/test_pricing.py::test_total" to "AssertionError: total(cart) == 118.0, got 120.0",
                "tests/test_orders.py::test_checkout" to "AssertionError: checkout(cart) == 236.0, got 240.0"
            )
        )
        val c3 = next(
            c2, "c93d5e2", "Add coupon codes, drop legacy discount", "Vikram S.", "2026-08-19",
            set = mapOf("shop/pricing.py" to SHOP_PRICING_3),
            faults = mapOf(
                "tests/test_pricing.py::test_discount" to "ImportError: cannot import name 'legacy_discount' from 'shop.pricing'"
            )
        )
        val c4 = next(
            c3, "d4e5f60", "Render receipts as PDF", "Meera K.", "2026-08-27",
            set = mapOf("shop/orders.py" to SHOP_ORDERS_4),
            faults = mapOf(
                "tests/test_orders.py::test_receipt" to "NameError: name 'print_pdf' is not defined",
                "tests/test_notify.py::test_order_email" to "NameError: name 'print_pdf' is not defined"
            )
        )
        val c5 = next(
            c4, "e5f6a71", "Move inventory into stock module", "Vikram S.", "2026-09-04",
            set = mapOf("shop/stock.py" to SHOP_STOCK_5, "shop/orders.py" to SHOP_ORDERS_5),
            remove = listOf("shop/inventory.py"),
            faults = mapOf(
                "tests/test_inventory.py::test_out_of_stock" to "AssertionError: reserve() accepted qty equal to stock",
                "tests/test_orders.py::test_checkout" to "ValueError: out of stock: SKU-1"
            )
        )
        val pricing = "shop/pricing.py"; val orders = "shop/orders.py"; val inv = "shop/inventory.py"
        val core = listOf("$pricing::total", "$pricing::subtotal", "$pricing::tax")
        val stock = listOf("$inv::reserve", "$inv::check_stock")
        return FixtureRepo(
            path = "/repos/demo-shop",
            defaultName = "demo-shop",
            description = "Small checkout service: pricing, orders, inventory and email notifications.",
            commits = listOf(c1, c2, c3, c4, c5),
            tests = listOf(
                TestCase("tests/test_pricing.py::test_tax", listOf("$pricing::tax"), 180),
                TestCase("tests/test_pricing.py::test_subtotal", listOf("$pricing::subtotal"), 150),
                TestCase("tests/test_pricing.py::test_total", core, 240),
                TestCase("tests/test_pricing.py::test_discount", listOf("$pricing::legacy_discount"), 120),
                TestCase("tests/test_orders.py::test_checkout", listOf("$orders::checkout") + core + stock, 420),
                TestCase("tests/test_orders.py::test_receipt", listOf("$orders::receipt", "$orders::checkout", "$orders::fmt") + core + stock, 610),
                TestCase("tests/test_orders.py::test_fmt", listOf("$orders::fmt"), 130),
                TestCase("tests/test_inventory.py::test_reserve", stock, 260),
                TestCase("tests/test_inventory.py::test_out_of_stock", stock, 300),
                TestCase("tests/test_notify.py::test_order_email",
                    listOf("shop/notify.py::order_email", "$orders::receipt", "$orders::checkout", "$orders::fmt") + core + stock, 1300),
                TestCase("tests/test_smoke.py::test_app_boots", emptyList(), 200)
            ),
            coverageBaseline = "a1b2c3d",
            infraBroken = mapOf("tests/test_smoke.py::test_app_boots" to "Worker image is missing optional dependency 'mailer'")
        )
    }

    // ---------------------------------------------------------------- inventory-api

    private const val API_DB_1 = """ROWS = []


def insert(row):
    ROWS.append(row)
    return len(ROWS) - 1


def fetch(row_id):
    return ROWS[row_id]


def fetch_all():
    return list(ROWS)
"""
    private const val API_DB_3 = """ROWS = []


def insert(row):
    ROWS.append(row)
    return len(ROWS) - 1


def fetch(row_id):
    return ROWS[row_id]


def fetch_all():
    return list(ROWS)


def paginate(rows, page, size):
    start = (page - 1) * size
    return rows[start:start + size]
"""
    private const val API_MODELS_1 = """class Item:
    def __init__(self, name, qty):
        self.name = name
        self.qty = qty

    def to_dict(self):
        return {"name": self.name, "qty": self.qty}


def validate(payload):
    return "name" in payload
"""
    private const val API_MODELS_2 = """class Item:
    def __init__(self, name, qty):
        self.name = name
        self.qty = qty

    def to_dict(self):
        return {"name": self.name, "qty": self.qty}


def validate(payload):
    if "name" not in payload:
        return False
    return int(payload.get("qty", 0)) >= 0
"""
    private const val API_HANDLERS_1 = """from api.models import Item, validate
from api.db import insert, fetch, fetch_all


def create_item(payload):
    if not validate(payload):
        return {"error": "invalid"}, 400
    item = Item(payload["name"], payload.get("qty", 0))
    return {"id": insert(item.to_dict())}, 201


def get_item(row_id):
    return fetch(row_id), 200


def list_items():
    return fetch_all(), 200
"""
    private const val API_HANDLERS_3 = """from api.models import Item, validate
from api.db import insert, fetch, fetch_all, paginate


def create_item(payload):
    if not validate(payload):
        return {"error": "invalid"}, 400
    item = Item(payload["name"], payload.get("qty", 0))
    return {"id": insert(item.to_dict())}, 201


def get_item(row_id):
    return fetch(row_id), 200


def list_items(page=1, size=20):
    return paginate(fetch_all(), page, size), 200
"""

    private fun inventoryApi(): FixtureRepo {
        val c1 = Commit(
            "1f0a9b2", "Inventory API: items, db, handlers", "Rohan P.", "2026-09-10",
            mapOf("api/db.py" to API_DB_1, "api/models.py" to API_MODELS_1, "api/handlers.py" to API_HANDLERS_1)
        )
        val c2 = next(
            c1, "2c7d3e4", "Validate quantity in create_item", "Rohan P.", "2026-09-16",
            set = mapOf("api/models.py" to API_MODELS_2),
            faults = mapOf("tests/test_models.py::test_validate" to "ValueError: invalid literal for int() with base 10: '-'")
        )
        val c3 = next(
            c2, "3e8f1a6", "Paginate the list endpoint", "Sana M.", "2026-09-25",
            set = mapOf("api/db.py" to API_DB_3, "api/handlers.py" to API_HANDLERS_3),
            faults = mapOf("tests/test_handlers.py::test_list_items" to "AssertionError: expected 25 rows, got 20")
        )
        val m = "api/models.py"; val h = "api/handlers.py"; val d = "api/db.py"
        return FixtureRepo(
            path = "/repos/inventory-api",
            defaultName = "inventory-api",
            description = "REST-style inventory handlers over an in-memory table.",
            commits = listOf(c1, c2, c3),
            tests = listOf(
                TestCase("tests/test_handlers.py::test_create_item",
                    listOf("$h::create_item", "$m::validate", "$m::Item.__init__", "$m::Item.to_dict", "$d::insert"), 350),
                TestCase("tests/test_handlers.py::test_get_item", listOf("$h::get_item", "$d::fetch"), 160),
                TestCase("tests/test_handlers.py::test_list_items", listOf("$h::list_items", "$d::fetch_all"), 180),
                TestCase("tests/test_models.py::test_validate", listOf("$m::validate"), 120),
                TestCase("tests/test_models.py::test_item_dict", listOf("$m::Item.__init__", "$m::Item.to_dict"), 110),
                TestCase("tests/test_db.py::test_insert", listOf("$d::insert"), 100),
                TestCase("tests/test_contract.py::test_api_contract", emptyList(), 250)
            ),
            coverageBaseline = "1f0a9b2"
        )
    }
}
