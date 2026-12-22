package org.koitharu.kotatsu.core.ui.widgets

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.text.buildSpannedString
import androidx.core.text.inSpans
import androidx.core.view.children
import androidx.lifecycle.findViewTreeLifecycleOwner
import coil3.ImageLoader
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import coil3.request.crossfade
import coil3.request.error
import coil3.request.fallback
import coil3.request.lifecycle
import coil3.request.placeholder
import coil3.request.transformations
import coil3.transform.RoundedCornersTransformation
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipDrawable
import com.google.android.material.chip.ChipGroup
import dagger.hilt.android.AndroidEntryPoint
import org.koitharu.kotatsu.R
import org.koitharu.kotatsu.core.ui.image.ChipIconTarget
import org.koitharu.kotatsu.core.util.ext.enqueueWith
import org.koitharu.kotatsu.core.util.ext.getThemeColor
import org.koitharu.kotatsu.core.util.ext.setProgressIcon
import org.koitharu.kotatsu.parsers.util.ifZero
import javax.inject.Inject
import com.google.android.material.R as materialR

@AndroidEntryPoint
class ChipsView @JvmOverloads constructor(
	context: Context,
	attrs: AttributeSet? = null,
	defStyleAttr: Int = materialR.attr.chipGroupStyle,
) : ChipGroup(context, attrs, defStyleAttr) {

	@Inject
	lateinit var coil: ImageLoader

	private var isLayoutSuppressedCompat = false
	private var isLayoutCalledOnSuppressed = false
	private val chipOnClickListener = InternalChipClickListener()
	private val chipOnCloseListener = OnClickListener {
		val chip = it as Chip
		val data = it.tag
		onChipCloseClickListener?.onChipCloseClick(chip, data) ?: onChipClickListener?.onChipClick(chip, data)
	}
	private val chipOnLongClickListener = OnLongClickListener {
		val chip = it as Chip
		val data = it.tag
		onChipLongClickListener?.onChipLongClick(chip, data) ?: false
	}
	private val chipStyle: Int
	private val iconsVisible: Boolean
	var onChipClickListener: OnChipClickListener? = null
		set(value) {
			field = value
			val isChipClickable = value != null
			children.forEach { it.isClickable = isChipClickable }
		}
	var onChipCloseClickListener: OnChipCloseClickListener? = null

	var onChipLongClickListener: OnChipLongClickListener? = null

	init {
		val ta = context.obtainStyledAttributes(attrs, R.styleable.ChipsView, defStyleAttr, 0)
		chipStyle = ta.getResourceId(R.styleable.ChipsView_chipStyle, R.style.Widget_Kotatsu_Chip)
		iconsVisible = ta.getBoolean(R.styleable.ChipsView_chipIconVisible, true)
		ta.recycle()

		if (isInEditMode) {
			setChips(
				List(5) {
					ChipModel(title = "Chip $it")
				},
			)
		}
	}

	override fun requestLayout() {
		if (isLayoutSuppressedCompat) {
			isLayoutCalledOnSuppressed = true
		} else {
			super.requestLayout()
		}
	}

	override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
		super.onMeasure(widthMeasureSpec, heightMeasureSpec)
		if (!isSingleLine || childCount <= 1) return
		var maxHeight = 0
		for (i in 0 until childCount) {
			val child = getChildAt(i) as? DataChip ?: continue
			if (child.visibility != GONE && !child.isIconOnly && child.measuredHeight > maxHeight) {
				maxHeight = child.measuredHeight
			}
		}
		if (maxHeight <= 0) return
		var adjusted = false
		for (i in 0 until childCount) {
			val child = getChildAt(i) as? DataChip ?: continue
			if (child.visibility != GONE && !child.isIconOnly && child.measuredHeight < maxHeight) {
				if (child.chipMinHeight < maxHeight.toFloat()) {
					child.chipMinHeight = maxHeight.toFloat()
					adjusted = true
				}
			}
		}
		if (adjusted) {
			super.onMeasure(widthMeasureSpec, heightMeasureSpec)
		}
	}

	fun setChips(items: Collection<ChipModel>) {
		suppressLayoutCompat(true)
		try {
			for ((i, model) in items.withIndex()) {
				val chip = getChildAt(i) as DataChip? ?: addChip()
				chip.bind(model)
			}
			if (childCount > items.size) {
				removeViews(items.size, childCount - items.size)
			}
		} finally {
			suppressLayoutCompat(false)
		}
	}

	private fun addChip() = DataChip(context).also { addView(it) }

	private fun suppressLayoutCompat(suppress: Boolean) {
		isLayoutSuppressedCompat = suppress
		if (!suppress) {
			if (isLayoutCalledOnSuppressed) {
				requestLayout()
				isLayoutCalledOnSuppressed = false
			}
		}
	}

	data class ChipModel(
		val title: CharSequence? = null,
		@StringRes val titleResId: Int = 0,
		@DrawableRes val icon: Int = 0,
		val iconData: Any? = null,
		@ColorRes val tint: Int = 0,
		val counter: Int = 0,
		val isChecked: Boolean = false,
		val isLoading: Boolean = false,
		val isDropdown: Boolean = false,
		val isCloseable: Boolean = false,
		val isCheckedIconVisible: Boolean = true,
		val isIconOnly: Boolean = false,
		val isEnabled: Boolean = true,
		val data: Any? = null,
	)

	private inner class DataChip(context: Context) : Chip(context) {

		private var model: ChipModel? = null
		val isIconOnly: Boolean
			get() = model?.isIconOnly == true
		private var imageRequest: Disposable? = null

		private val defaultStrokeColor: ColorStateList?
		private val defaultTextColor: ColorStateList?
		private var defaultChipStartPadding = 0f
		private var defaultChipEndPadding = 0f
		private var defaultIconStartPadding = 0f
		private var defaultIconEndPadding = 0f
		private var defaultTextStartPadding = 0f
		private var defaultTextEndPadding = 0f
		private var defaultChipMinHeight = 0f
		private var defaultChipIconSize = 0f
		private var defaultMinimumWidth = 0
		private var defaultMinimumHeight = 0
		private var defaultMinWidth = 0
		private var defaultGravity = Gravity.CENTER_VERTICAL

		init {
			val drawable = ChipDrawable.createFromAttributes(context, null, 0, chipStyle)
			setChipDrawable(drawable)
			defaultStrokeColor = chipStrokeColor
			// ChipDrawable ignores android:textColor on the style (it only reads android:textAppearance),
			// so resolve android:textColor from chipStyle directly to pick up filter text selectors.
			val textColorAttrs = context.obtainStyledAttributes(chipStyle, intArrayOf(android.R.attr.textColor))
			val styledTextColor = try {
				textColorAttrs.getColorStateList(0)
			} finally {
				textColorAttrs.recycle()
			} ?: drawable.textAppearance?.textColor ?: textColors
			defaultTextColor = styledTextColor
			if (styledTextColor != null) {
				setTextColor(styledTextColor)
			}
			defaultChipStartPadding = chipStartPadding
			defaultChipEndPadding = chipEndPadding
			defaultIconStartPadding = iconStartPadding
			defaultIconEndPadding = iconEndPadding
			defaultTextStartPadding = textStartPadding
			defaultTextEndPadding = textEndPadding
			defaultChipMinHeight = chipMinHeight
			defaultChipIconSize = chipIconSize
			defaultMinimumWidth = minimumWidth
			defaultMinimumHeight = minimumHeight
			defaultMinWidth = minWidth
			defaultGravity = gravity
			isChipIconVisible = false
			setOnCloseIconClickListener(chipOnCloseListener)
			setEnsureMinTouchTargetSize(false)
			setOnClickListener(chipOnClickListener)
			setOnLongClickListener(chipOnLongClickListener)
			isElegantTextHeight = false
		}

		fun bind(model: ChipModel) {
			if (this.model == model) {
				return
			}
			this.model = model

			if (model.counter > 0) {
				text = buildSpannedString {
					if (model.titleResId == 0) {
						append(model.title)
					} else {
						append(context.getString(model.titleResId))
					}
					append(' ')
					append(' ')
					inSpans(
						ForegroundColorSpan(
							if (model.isChecked) {
								ColorUtils.setAlphaComponent(
									context.getThemeColor(materialR.attr.colorOnSecondaryContainer, Color.LTGRAY),
									184,
								)
							} else {
								context.getThemeColor(materialR.attr.colorOnSurfaceVariant, Color.LTGRAY)
							},
						),
						RelativeSizeSpan(0.74f),
					) {
						append(model.counter.toString())
					}
				}
			} else if (model.titleResId == 0) {
				text = model.title
			} else {
				setText(model.titleResId)
			}
			applyIconOnlyStyle(model.isIconOnly)
			isClickable = onChipClickListener != null
			if (model.isChecked) {
				isCheckable = true
				isChecked = true
			} else {
				isChecked = false
				isCheckable = false
			}
			if (model.tint == 0) {
				chipStrokeColor = defaultStrokeColor
				defaultTextColor?.let(::setTextColor)
			} else {
				val tint = ContextCompat.getColorStateList(context, model.tint)
				chipStrokeColor = tint
				setTextColor(tint)
			}
			bindIcon(model)
			isCheckedIconVisible = model.isChecked && !model.isDropdown && model.isCheckedIconVisible
			isCloseIconVisible = if (model.isCloseable || model.isDropdown) {
				setCloseIconResource(
					if (model.isDropdown) R.drawable.ic_expand_more else materialR.drawable.ic_m3_chip_close,
				)
				true
			} else {
				false
			}
			tag = model.data
		}

		private fun applyIconOnlyStyle(isIconOnly: Boolean) {
			if (isIconOnly) {
				text = null
				val chipSize = defaultChipMinHeight
				val iconSize = resources.getDimension(materialR.dimen.m3_chip_icon_size)
				val horizontalPadding = (chipSize - iconSize) / 2f
				// fixed square width: minWidth alone lets a recycled chip keep a wider intrinsic
				// width from its previous text state, rendering wide with the icon pinned left
				layoutParams?.let { lp ->
					if (lp.width != chipSize.toInt()) {
						lp.width = chipSize.toInt()
						layoutParams = lp
					}
				}
				minimumWidth = chipSize.toInt()
				minWidth = chipSize.toInt()
				minimumHeight = chipSize.toInt()
				gravity = Gravity.CENTER
				chipMinHeight = chipSize
				chipIconSize = iconSize
				chipStartPadding = horizontalPadding
				chipEndPadding = horizontalPadding
				iconStartPadding = 0f
				iconEndPadding = 0f
				textStartPadding = 0f
				textEndPadding = 0f
			} else {
				layoutParams?.let { lp ->
					if (lp.width != ViewGroup.LayoutParams.WRAP_CONTENT) {
						lp.width = ViewGroup.LayoutParams.WRAP_CONTENT
						layoutParams = lp
					}
				}
				minimumWidth = defaultMinimumWidth
				minWidth = defaultMinWidth
				minimumHeight = defaultMinimumHeight
				gravity = defaultGravity
				chipMinHeight = defaultChipMinHeight
				chipIconSize = defaultChipIconSize
				chipStartPadding = defaultChipStartPadding
				chipEndPadding = defaultChipEndPadding
				iconStartPadding = defaultIconStartPadding
				iconEndPadding = defaultIconEndPadding
				textStartPadding = defaultTextStartPadding
				textEndPadding = defaultTextEndPadding
			}
		}

		override fun toggle() = Unit

		private fun bindIcon(model: ChipModel) {
			when {
				model.isChecked && !model.isDropdown && model.isCheckedIconVisible -> disposeIcon()

				model.isLoading -> {
					imageRequest?.dispose()
					imageRequest = null
					isChipIconVisible = true
					setProgressIcon()
				}

				!iconsVisible -> disposeIcon()

				model.isIconOnly && model.icon != 0 -> {
					imageRequest?.dispose()
					imageRequest = null
					setChipIconResource(model.icon)
					isChipIconVisible = true
				}

				model.iconData != null -> {
					val placeholder = model.icon.ifZero { materialR.drawable.navigation_empty_icon }
					imageRequest = ImageRequest.Builder(context)
						.data(model.iconData)
						.crossfade(false)
						.size(resources.getDimensionPixelSize(materialR.dimen.m3_chip_icon_size))
						.target(ChipIconTarget(this))
						.placeholder(placeholder)
						.fallback(placeholder)
						.lifecycle(this@ChipsView.findViewTreeLifecycleOwner())
						.error(placeholder)
						.transformations(RoundedCornersTransformation(resources.getDimension(R.dimen.chip_icon_corner)))
						.allowRgb565(true)
						.enqueueWith(coil)
					isChipIconVisible = true
				}

				model.icon != 0 -> {
					imageRequest?.dispose()
					imageRequest = null
					setChipIconResource(model.icon)
					isChipIconVisible = true
				}

				else -> disposeIcon()
			}
		}

		private fun disposeIcon() {
			imageRequest?.dispose()
			imageRequest = null
			chipIcon = null
			isChipIconVisible = false
		}
	}

	private inner class InternalChipClickListener : OnClickListener {
		override fun onClick(v: View?) {
			val chip = v as? DataChip ?: return
			onChipClickListener?.onChipClick(chip, chip.tag)
		}
	}

	fun interface OnChipClickListener {

		fun onChipClick(chip: Chip, data: Any?)
	}

	fun interface OnChipCloseClickListener {

		fun onChipCloseClick(chip: Chip, data: Any?)
	}

	fun interface OnChipLongClickListener {

		fun onChipLongClick(chip: Chip, data: Any?): Boolean
	}
}
