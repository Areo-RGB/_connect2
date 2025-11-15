package com.motiondetector.lobby

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.motiondetector.R

class ParticipantRoleAdapter(
    private val context: Context,
    private val isHostProvider: () -> Boolean,
    private val onRoleChanged: (deviceId: String, DeviceRole?) -> Unit
) : ListAdapter<ParticipantState, ParticipantRoleAdapter.ParticipantViewHolder>(Diff) {

    private val roleEntries: List<Pair<String, DeviceRole?>> = listOf(
        context.getString(R.string.role_unassigned) to null
    ) + DeviceRole.values().map { role -> context.getString(role.displayNameRes()) to role }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ParticipantViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_participant_role, parent, false)
        return ParticipantViewHolder(view)
    }

    override fun onBindViewHolder(holder: ParticipantViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ParticipantViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {

        private val deviceIdText: TextView = itemView.findViewById(R.id.deviceIdText)
        private val roleSpinner: Spinner = itemView.findViewById(R.id.roleSpinner)
        private val roleValueText: TextView = itemView.findViewById(R.id.roleValueText)
        private val lanStatusText: TextView = itemView.findViewById(R.id.lanStatusText)

        init {
            val items = roleEntries.map { it.first }
            roleSpinner.adapter = ArrayAdapter(
                context,
                android.R.layout.simple_spinner_dropdown_item,
                items
            )
        }

        fun bind(participant: ParticipantState) {
            deviceIdText.text = participant.deviceId
            lanStatusText.text = if (participant.lanReady) {
                context.getString(R.string.lan_ready_label)
            } else {
                context.getString(R.string.lan_waiting_label)
            }

            val isHost = isHostProvider()
            roleSpinner.visibility = if (isHost) View.VISIBLE else View.GONE
            roleValueText.visibility = if (isHost) View.GONE else View.VISIBLE

            val targetIndex = roleEntries.indexOfFirst { it.second == participant.role }
                .takeIf { it >= 0 } ?: 0

            if (isHost) {
                var suppress = true
                roleSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(
                        parent: AdapterView<*>?,
                        view: View?,
                        position: Int,
                        id: Long
                    ) {
                        if (suppress) {
                            suppress = false
                            return
                        }
                        val role = roleEntries[position].second
                        onRoleChanged(participant.deviceId, role)
                    }

                    override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                }
                roleSpinner.setSelection(targetIndex, false)
            } else {
                val label = participant.role?.let { context.getString(it.displayNameRes()) }
                    ?: context.getString(R.string.role_unassigned)
                roleValueText.text = label
            }
        }
    }

    companion object {
        private val Diff = object : DiffUtil.ItemCallback<ParticipantState>() {
            override fun areItemsTheSame(oldItem: ParticipantState, newItem: ParticipantState): Boolean =
                oldItem.deviceId == newItem.deviceId

            override fun areContentsTheSame(oldItem: ParticipantState, newItem: ParticipantState): Boolean =
                oldItem == newItem
        }
    }
}

private fun DeviceRole.displayNameRes(): Int = when (this) {
    DeviceRole.START -> R.string.role_start
    DeviceRole.SPLIT -> R.string.role_split
    DeviceRole.FINISH -> R.string.role_finish
}

