package com.example.learnitall.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.example.learnitall.R
import com.example.learnitall.data.Profile

/** Grid of shelf doors (mockup page 3). */
class DoorAdapter(
    private val onPick: (Profile) -> Unit,
    private val onSetPin: (Profile) -> Unit,
) : RecyclerView.Adapter<DoorAdapter.Holder>() {

    data class Door(
        val profile: Profile,
        val ageLabel: String,
        val letter: String,
        val name: String,
        val tagline: String,
        val count: String,
        val color: Int,
        /** Teen / adult doors (15+) accept a grown-up PIN (page 3 hint). */
        val canPin: Boolean,
    )

    private val doors = mutableListOf<Door>()

    fun submit(list: List<Door>) {
        doors.clear()
        doors.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_door, parent, false)
        return Holder(view)
    }

    override fun getItemCount(): Int = doors.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(doors[position])
    }

    inner class Holder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val root: View = itemView.findViewById(R.id.door_root)
        private val band: View = itemView.findViewById(R.id.door_band)
        private val age: TextView = itemView.findViewById(R.id.door_age)
        private val avatar: View = itemView.findViewById(R.id.door_avatar)
        private val letter: TextView = itemView.findViewById(R.id.door_letter)
        private val name: TextView = itemView.findViewById(R.id.door_name)
        private val tagline: TextView = itemView.findViewById(R.id.door_tagline)
        private val count: TextView = itemView.findViewById(R.id.door_count)

        init {
            FocusFx.bind(root, radiusDp = 14f, lift = true)
        }

        fun bind(door: Door) {
            val tint = android.content.res.ColorStateList.valueOf(door.color)
            band.backgroundTintList = tint
            avatar.backgroundTintList = tint
            count.backgroundTintList = null
            age.text = door.ageLabel
            letter.text = door.letter
            name.text = door.name
            tagline.text = door.tagline
            count.text = door.count
            count.setTextColor(door.color)
            root.setOnClickListener { onPick(door.profile) }
            root.setOnLongClickListener {
                if (door.canPin) {
                    onSetPin(door.profile)
                    true
                } else {
                    false
                }
            }
        }
    }
}
