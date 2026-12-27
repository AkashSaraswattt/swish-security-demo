package dev.demo.anticlonegateway.ui

/** Mock catalogue only — invented sample data, nothing fetched from Swish. */
data class Dish(val id: Int, val name: String, val price: Int, val veg: Boolean, val serves: String, val tag: String?, val tint: Int, val food: Int, val garnish: Int)
data class Category(val title: String, val dishes: List<Dish>)

object MockData {
    val categories = listOf(
        Category("Meals", listOf(
            Dish(1, "Butter Paneer Rice Bowl", 259, true, "Serves 1", "Bestseller", 0xFFFBE3D3.toInt(), 0xFFE9822B.toInt(), 0xFFFFD54F.toInt()),
            Dish(2, "Dal Makhani Rice Bowl", 189, true, "Serves 1", "Bestseller", 0xFFF3E6D6.toInt(), 0xFF8D5524.toInt(), 0xFFFFF3C4.toInt()),
            Dish(3, "Egg Curry Rice Bowl", 219, false, "Serves 1", null, 0xFFFFEBC9.toInt(), 0xFFF2A33A.toInt(), 0xFFFFFFFF.toInt()),
            Dish(4, "Veg Pulao Bowl", 169, true, "Serves 1", null, 0xFFE6F3D9.toInt(), 0xFFC8A951.toInt(), 0xFF66BB6A.toInt()))),
        Category("Snacks", listOf(
            Dish(5, "Cheese Corn Poppers", 199, true, "8 Pieces", null, 0xFFFFE9CC.toInt(), 0xFFE8A13A.toInt(), 0xFFFFD54F.toInt()),
            Dish(6, "Masala Maggi", 109, true, "Serves 1", "Bestseller", 0xFFFFF0B8.toInt(), 0xFFE5B72E.toInt(), 0xFFEF5350.toInt()),
            Dish(7, "Aloo Tikki Chaat", 149, true, "Serves 1", null, 0xFFE3EEDC.toInt(), 0xFFD9A441.toInt(), 0xFFB71C1C.toInt()),
            Dish(8, "Chicken Roll", 179, false, "Serves 1", null, 0xFFF6DFD0.toInt(), 0xFFB5651D.toInt(), 0xFF81C784.toInt()))),
        Category("Beverages", listOf(
            Dish(9, "Classic Cold Coffee", 129, true, "300 ml", "Bestseller", 0xFFEADBCB.toInt(), 0xFF6D4C41.toInt(), 0xFFFFFFFF.toInt()),
            Dish(10, "Masala Chai", 59, true, "200 ml", null, 0xFFF0E0CC.toInt(), 0xFFB07A43.toInt(), 0xFFFFFFFF.toInt()),
            Dish(11, "Fresh Lime Soda", 79, true, "300 ml", null, 0xFFE4F5D8.toInt(), 0xFF9CCC65.toInt(), 0xFFFFF59D.toInt()))))
    val all get() = categories.flatMap { it.dishes }
}
