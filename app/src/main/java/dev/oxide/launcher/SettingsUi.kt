package dev.oxide.launcher

import android.app.Activity
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.Switch

internal fun Activity.bindSwitch(id: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    findViewById<Switch>(id).apply {
        isChecked = checked
        setOnCheckedChangeListener { _, value -> onChange(value) }
    }
}

internal fun <T> Activity.bindSpinner(
    id: Int,
    values: Array<T>,
    selected: T,
    onSelect: (T) -> Unit,
) where T : Enum<T>, T : Labelled {
    findViewById<Spinner>(id).apply {
        adapter = ArrayAdapter(
            this@bindSpinner,
            android.R.layout.simple_spinner_dropdown_item,
            values.map { getString(it.label) },
        )
        setSelection(values.indexOf(selected), false)
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: android.view.View?,
                position: Int,
                rowId: Long,
            ) {
                onSelect(values[position])
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }
}
