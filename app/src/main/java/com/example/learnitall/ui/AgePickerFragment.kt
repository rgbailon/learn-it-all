package com.example.learnitall.ui

import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.learnitall.MainActivity
import com.example.learnitall.R
import com.example.learnitall.app.AppState
import com.example.learnitall.data.AgeShelf
import com.example.learnitall.data.ContentRepository
import com.example.learnitall.data.Profile

/**
 * "Who is learning today?" — the seven shelf doors plus added profiles
 * (mockup page 3). Picking a door activates its profile and enters Home.
 * Long-press a teen / adult door (15+) to set the grown-up PIN.
 */
class AgePickerFragment : Fragment() {

    private var adapter: DoorAdapter? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = inflater.inflate(R.layout.fragment_age_picker, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        view.findViewById<TextView>(R.id.hint_text).setText(R.string.hint_age_shelves)

        val grid: RecyclerView = view.findViewById(R.id.door_grid)
        grid.layoutManager = GridLayoutManager(requireContext(), 4)
        grid.isNestedScrollingEnabled = false
        val doorAdapter = DoorAdapter(
            onPick = { profile -> pickProfile(profile) },
            onSetPin = { profile -> promptSetPin(profile) },
        )
        adapter = doorAdapter
        grid.adapter = doorAdapter

        view.findViewById<TextView>(R.id.add_profile).apply {
            FocusFx.bind(this, radiusDp = 10f, lift = false)
            setOnClickListener { promptAddProfile() }
        }
        reload()
    }

    fun reload() {
        adapter?.submit(buildDoors())
    }

    private fun buildDoors(): List<DoorAdapter.Door> {
        val app = AppState
        val doors = mutableListOf<DoorAdapter.Door>()

        // The seven shelf doors, one per stage (mockup page 3)
        for (shelf in ContentRepository.shelves) {
            val profile = app.profiles.byShelf(shelf.id) ?: continue
            doors.add(doorFor(profile, shelf))
        }
        // Custom profiles added by the family
        for (profile in app.profiles.profiles.filter { it.custom }) {
            val shelf = ContentRepository.shelves.firstOrNull { it.stage == profile.stage }
                ?: ContentRepository.shelves.first()
            doors.add(doorFor(profile, shelf))
        }
        return doors
    }

    private fun doorFor(profile: Profile, shelf: AgeShelf): DoorAdapter.Door =
        DoorAdapter.Door(
            profile = profile,
            ageLabel = shelf.ageLabel,
            letter = profile.letter,
            name = profile.name.uppercase(),
            tagline = if (profile.custom) {
                "Age ${profile.age} · ${profile.language}" +
                    (profile.secondLanguage?.let { "/$it" } ?: "")
            } else {
                shelf.profileTagline
            },
            count = getString(R.string.categories_count, shelf.categoryCount),
            color = shelf.color,
            canPin = shelf.stage >= 4,
        )

    private fun pickProfile(profile: Profile) {
        val activate = {
            AppState.profiles.setActive(profile)
            (activity as? MainActivity)?.onProfileChanged()
        }
        if (!profile.pin.isNullOrBlank()) {
            val input = EditText(requireContext()).apply {
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                hint = getString(R.string.enter_pin)
            }
            AlertDialog.Builder(requireContext())
                .setTitle(profile.name)
                .setView(input)
                .setPositiveButton(R.string.save) { _, _ ->
                    if (input.text.toString() == profile.pin) activate()
                    else toast(R.string.wrong_pin)
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        } else {
            activate()
        }
    }

    private fun promptSetPin(profile: Profile) {
        val input = EditText(requireContext()).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.profile_pin)
            setText(profile.pin ?: "")
        }
        AlertDialog.Builder(requireContext())
            .setTitle(getString(R.string.enter_pin))
            .setView(input)
            .setPositiveButton(R.string.save) { _, _ ->
                AppState.profiles.setPin(profile.id, input.text.toString())
                reload()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun promptAddProfile() {
        val container = android.widget.LinearLayout(requireContext()).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(48, 24, 48, 24)
        }
        fun field(hint: String, type: Int): EditText =
            EditText(requireContext()).apply {
                this.hint = hint
                inputType = type
            }
        val name = field(getString(R.string.profile_name), InputType.TYPE_CLASS_TEXT)
        val age = field(getString(R.string.profile_age), InputType.TYPE_CLASS_NUMBER)
        val language = field(getString(R.string.profile_language), InputType.TYPE_CLASS_TEXT)
        val pin = field(getString(R.string.profile_pin), InputType.TYPE_CLASS_NUMBER)
        listOf(name, age, language, pin).forEach { container.addView(it) }

        AlertDialog.Builder(requireContext())
            .setTitle(getString(R.string.add_profile_title))
            .setView(container)
            .setPositiveButton(R.string.save) { _, _ ->
                val ageVal = age.text.toString().toIntOrNull() ?: 6
                AppState.profiles.addCustom(
                    name = name.text.toString(),
                    age = ageVal,
                    language = language.text.toString(),
                    pin = pin.text.toString(),
                )
                reload()
                (activity as? MainActivity)?.onProfileChanged()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun toast(resId: Int) {
        android.widget.Toast.makeText(requireContext(), resId, android.widget.Toast.LENGTH_SHORT)
            .show()
    }
}
