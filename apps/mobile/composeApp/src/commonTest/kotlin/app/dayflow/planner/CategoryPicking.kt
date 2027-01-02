package app.dayflow.planner

import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryPaint
import app.dayflow.task.rgbToHsv

/** Opens the icon dialog, picks [icon] and applies it, as a user does. */
internal fun CategoriesViewModel.selectIcon(icon: CategoryIcon) {
    openIconPicker()
    chooseIcon(icon)
    applyPicker()
}

/** Opens the color dialog, picks or mixes [color] and applies it. */
internal fun CategoriesViewModel.selectColor(color: CategoryPaint) {
    openColorPicker()
    when (color) {
        is CategoryPaint.Named -> chooseColor(color.color)
        is CategoryPaint.Custom -> mixColor(rgbToHsv(color.rgb))
    }
    applyPicker()
}
