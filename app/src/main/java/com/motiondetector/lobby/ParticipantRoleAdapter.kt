package com.motiondetector.lobby

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.text.Editable
import android.text.TextWatcher
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.motiondetector.R

class ParticipantRoleAdapter(
    private val context: Context,
    private val isHostProvider: () -> Boolean,
    private val onRoleChanged: (deviceId: String, DeviceRole?, Float?) -> Unit
) : ListAdapter<ParticipantState, ParticipantRoleAdapter.ParticipantViewHolder>(Diff) {

    private val roleEntries: List<Pair<String, DeviceRole?>> = listOf(
        context.getString(R.string.role_unassigned) to null
    ) + DeviceRole.values().map { role -> context.getString(role.displayNameRes) to role }

    private val distanceOptions: List<Pair<String, Float?>> = listOf(
        "5m" to 5f,
        "10m" to 10f,
        "15m" to 15f,
        "20m" to 20f,
        "25m" to 25f,
        "30m" to 30f,
        "Custom" to null
    )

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
        private val distanceContainer: LinearLayout = itemView.findViewById(R.id.distanceContainer)
        private val distanceSpinner: Spinner = itemView.findViewById(R.id.distanceSpinner)
        private val distanceInput: EditText = itemView.findViewById(R.id.distanceInput)
        private val lanStatusText: TextView = itemView.findViewById(R.id.lanStatusText)
        
        private var currentParticipant: ParticipantState? = null
        private var isUpdatingDistance = false
        private var suppressSpinnerSelection = true
        private var suppressDistanceSpinnerSelection = true

        init {
            val items = roleEntries.map { it.first }
            roleSpinner.adapter = ArrayAdapter(
                context,
                android.R.layout.simple_spinner_dropdown_item,
                items
            )

            val distanceItems = distanceOptions.map { it.first }
            distanceSpinner.adapter = ArrayAdapter(
                context,
                android.R.layout.simple_spinner_dropdown_item,
                distanceItems
            )
        }

        fun bind(participant: ParticipantState) {
            currentParticipant = participant
            deviceIdText.text = participant.deviceName ?: participant.deviceId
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

            // Show distance input only for splits and finish roles (host only)
            val showDistance = isHost && participant.role != null && 
                (participant.role!!.isSplitRole() || participant.role == DeviceRole.FINISH)
            distanceContainer.visibility = if (showDistance) View.VISIBLE else View.GONE

            // Set distance value and spinner selection
            if (!isUpdatingDistance) {
                // Find the distance option that matches or default to Custom
                val distanceIndex = distanceOptions.indexOfFirst { it.second == participant.distanceMeters }
                    .takeIf { it >= 0 } ?: distanceOptions.indexOfLast { it.first == "Custom" }

                // Set spinner selection
                suppressDistanceSpinnerSelection = true
                distanceSpinner.setSelection(distanceIndex, false)
                suppressDistanceSpinnerSelection = false

                // Show/hide custom input based on selection
                val isCustomSelected = distanceOptions[distanceIndex].first == "Custom"
                distanceInput.visibility = if (isCustomSelected) View.VISIBLE else View.GONE

                // Set custom distance value if custom is selected
                if (isCustomSelected && participant.distanceMeters != null) {
                    distanceInput.setText(participant.distanceMeters.toString())
                } else if (!isCustomSelected) {
                    distanceInput.setText("")
                }
            }

            if (isHost) {
                // Suppress spinner selection when rebinding to prevent unwanted role changes
                suppressSpinnerSelection = true
                roleSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(
                        parent: AdapterView<*>?,
                        view: View?,
                        position: Int,
                        id: Long
                    ) {
                        if (suppressSpinnerSelection) {
                            suppressSpinnerSelection = false
                            return
                        }
                        val role = roleEntries[position].second
                        val distance = getCurrentDistance()
                        onRoleChanged(participant.deviceId, role, distance)
                    }

                    override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                }

                // Set up distance spinner listener
                distanceSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(
                        parent: AdapterView<*>?,
                        view: View?,
                        position: Int,
                        id: Long
                    ) {
                        if (suppressDistanceSpinnerSelection) {
                            return
                        }

                        val isCustomSelected = distanceOptions[position].first == "Custom"
                        distanceInput.visibility = if (isCustomSelected) View.VISIBLE else View.GONE

                        // Update distance immediately for preset values
                        if (!isCustomSelected) {
                            val distance = distanceOptions[position].second
                            val current = currentParticipant ?: return
                            val role = current.role
                            if (role != null && (role.isSplitRole() || role == DeviceRole.FINISH)) {
                                isUpdatingDistance = true
                                suppressSpinnerSelection = true // Suppress role spinner updates
                                onRoleChanged(current.deviceId, role, distance)
                                isUpdatingDistance = false
                                suppressSpinnerSelection = false
                            }
                        }
                    }

                    override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                }

                // Update distance when text changes
                distanceInput.removeTextChangedListener(null)
                distanceInput.addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        // Only update for custom values (not preset ones)
                        val distanceSpinnerPosition = distanceSpinner.selectedItemPosition
                        val isCustomSelected = distanceOptions.getOrNull(distanceSpinnerPosition)?.first == "Custom"

                        if (isCustomSelected) {
                            // Use current participant to avoid stale references
                            val current = currentParticipant ?: return
                            val role = current.role
                            if (role != null && (role.isSplitRole() || role == DeviceRole.FINISH)) {
                                val distance = s?.toString()?.toFloatOrNull()
                                // Only update distance, keep the same role
                                isUpdatingDistance = true
                                suppressSpinnerSelection = true // Suppress spinner updates during distance change
                                onRoleChanged(current.deviceId, role, distance)
                                isUpdatingDistance = false
                                suppressSpinnerSelection = false
                            }
                        }
                    }
                })
                
                roleSpinner.setSelection(targetIndex, false)
                suppressSpinnerSelection = false
            } else {
                val label = participant.role?.let { context.getString(it.displayNameRes) }
                    ?: context.getString(R.string.role_unassigned)
                roleValueText.text = label
            }
        }

        private fun getCurrentDistance(): Float? {
            val distanceSpinnerPosition = distanceSpinner.selectedItemPosition
            val selectedOption = distanceOptions.getOrNull(distanceSpinnerPosition)

            return if (selectedOption?.first == "Custom") {
                distanceInput.text.toString().toFloatOrNull()
            } else {
                selectedOption?.second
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

