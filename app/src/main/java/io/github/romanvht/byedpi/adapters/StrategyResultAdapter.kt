package io.github.romanvht.byedpi.adapters

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import io.github.romanvht.byedpi.R
import io.github.romanvht.byedpi.data.StrategyResult
import io.github.romanvht.byedpi.utility.ClipboardUtils
import io.github.romanvht.byedpi.utility.PresetUtils

class StrategyResultAdapter(
    private val context: Context,
    private val onApply: (String) -> Unit
) : RecyclerView.Adapter<StrategyResultAdapter.StrategyViewHolder>() {

    private var isTesting = false
    private val strategies = mutableListOf<StrategyResult>()
    private val presetTitles: Map<String, String> = PresetUtils.getPresets(context)
        .associate { it.command.trim() to it.title }

    class StrategyViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val strategyTitleView: TextView = view.findViewById(R.id.strategyTitleView)
        val percentBadgeView: TextView = view.findViewById(R.id.percentBadgeView)
        val commandTextView: TextView = view.findViewById(R.id.commandTextView)
        val progressLayout: LinearLayout = view.findViewById(R.id.progressLayout)
        val progressBar: ProgressBar = view.findViewById(R.id.progressBar)
        val progressTextView: TextView = view.findViewById(R.id.progressTextView)
        val expandButton: LinearLayout = view.findViewById(R.id.expandButton)
        val expandTextView: TextView = view.findViewById(R.id.expandTextView)
        val expandIcon: ImageView = view.findViewById(R.id.expandIcon)
        val applyButton: TextView = view.findViewById(R.id.applyButton)
        val sitesRecyclerView: RecyclerView = view.findViewById(R.id.sitesRecyclerView)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): StrategyViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_strategy_result, parent, false)
        val holder = StrategyViewHolder(view)

        holder.commandTextView.setOnClickListener {
            val position = holder.bindingAdapterPosition
            if (position != RecyclerView.NO_POSITION) {
                showCommandMenu(strategies[position].command)
            }
        }

        holder.applyButton.setOnClickListener {
            val position = holder.bindingAdapterPosition
            if (position != RecyclerView.NO_POSITION && !isTesting) {
                onApply(strategies[position].command)
            }
        }

        holder.expandButton.setOnClickListener {
            val position = holder.bindingAdapterPosition
            if (position != RecyclerView.NO_POSITION) {
                strategies[position].isExpanded = !strategies[position].isExpanded
                notifyItemChanged(position)
            }
        }

        return holder
    }

    @SuppressLint("SetTextI18n")
    override fun onBindViewHolder(holder: StrategyViewHolder, position: Int) {
        val strategy = strategies[position]

        val friendlyTitle = presetTitles[strategy.command.trim()]
            ?: context.getString(R.string.test_strategy_fallback_title, position + 1)
        holder.strategyTitleView.text = friendlyTitle
        holder.commandTextView.text = strategy.command

        bindProgressAndBadge(holder, strategy)

        holder.applyButton.visibility = if (isTesting) View.GONE else View.VISIBLE

        if (strategy.siteResults.isNotEmpty()) {
            holder.expandButton.visibility = View.VISIBLE

            if (strategy.isExpanded) {
                holder.expandTextView.text = context.getString(R.string.test_hide_details_count)
                holder.expandIcon.rotation = 180f
                holder.sitesRecyclerView.visibility = View.VISIBLE

                val siteAdapter = SiteResultAdapter()
                holder.sitesRecyclerView.layoutManager = LinearLayoutManager(context)
                holder.sitesRecyclerView.adapter = siteAdapter
                siteAdapter.updateSites(strategy.siteResults)
            } else {
                holder.expandTextView.text = context.getString(
                    R.string.test_show_details_count,
                    strategy.successCount,
                    strategy.totalRequests.coerceAtLeast(strategy.siteResults.size),
                )
                holder.expandIcon.rotation = 0f
                holder.sitesRecyclerView.visibility = View.GONE
            }
        } else {
            holder.expandButton.visibility = View.GONE
            holder.sitesRecyclerView.visibility = View.GONE
        }
    }

    @SuppressLint("SetTextI18n")
    override fun onBindViewHolder(holder: StrategyViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            super.onBindViewHolder(holder, position, payloads)
        } else {
            val strategy = strategies[position]
            bindProgressAndBadge(holder, strategy)

            if (strategy.siteResults.isNotEmpty()) {
                if (holder.expandButton.isGone) {
                    holder.expandButton.visibility = View.VISIBLE
                }
                if (!strategy.isExpanded) {
                    holder.expandTextView.text = context.getString(
                        R.string.test_show_details_count,
                        strategy.successCount,
                        strategy.totalRequests.coerceAtLeast(strategy.siteResults.size),
                    )
                }
            }

            if (strategy.isExpanded && holder.sitesRecyclerView.isVisible) {
                val adapter = holder.sitesRecyclerView.adapter
                if (adapter is SiteResultAdapter) {
                    adapter.updateSites(strategy.siteResults)
                }
            }
        }
    }

    @SuppressLint("SetTextI18n")
    private fun bindProgressAndBadge(holder: StrategyViewHolder, strategy: StrategyResult) {
        if (strategy.totalRequests > 0) {
            holder.progressLayout.visibility = View.VISIBLE
            holder.progressTextView.visibility = View.VISIBLE

            val inProgress = isTesting && !strategy.isCompleted
            if (inProgress) {
                holder.progressBar.isIndeterminate = true
                holder.progressTextView.text = formatProgressText(strategy)
                holder.percentBadgeView.visibility = View.VISIBLE
                holder.percentBadgeView.text = "…"
                styleBadge(
                    holder.percentBadgeView,
                    bgAttr = R.attr.appSurfaceElevated,
                    fgAttr = R.attr.appTextSecondary,
                    bgFallback = R.color.m3_dark_elevated,
                    fgFallback = R.color.m3_dark_text_secondary,
                )
            } else {
                holder.progressBar.isIndeterminate = false
                holder.progressBar.max = strategy.totalRequests
                holder.progressBar.progress = strategy.successCount
                holder.progressTextView.text = formatProgressText(strategy)

                val pct = strategy.successPercentage
                holder.percentBadgeView.visibility = View.VISIBLE
                holder.percentBadgeView.text = "$pct%"
                when {
                    pct >= 80 -> styleBadge(
                        holder.percentBadgeView,
                        bgAttr = R.attr.appAccentGreenSoft,
                        fgAttr = R.attr.appAccentGreen,
                        bgFallback = R.color.m3_dark_green_soft,
                        fgFallback = R.color.m3_dark_green,
                    )
                    pct >= 50 -> styleBadge(
                        holder.percentBadgeView,
                        bgAttr = R.attr.appAccentAmberSoft,
                        fgAttr = R.attr.appAccentAmber,
                        bgFallback = R.color.m3_dark_amber_soft,
                        fgFallback = R.color.m3_dark_amber,
                    )
                    else -> styleBadge(
                        holder.percentBadgeView,
                        bgAttr = R.attr.appSurfaceElevated,
                        fgAttr = R.attr.appTextSecondary,
                        bgFallback = R.color.m3_dark_elevated,
                        fgFallback = R.color.m3_dark_text_secondary,
                    )
                }
            }
        } else {
            holder.progressLayout.visibility = View.GONE
            holder.percentBadgeView.visibility = View.GONE
        }
    }

    private fun styleBadge(
        view: TextView,
        bgAttr: Int,
        fgAttr: Int,
        bgFallback: Int,
        fgFallback: Int,
    ) {
        val bg = MaterialColors.getColor(view, bgAttr, ContextCompat.getColor(context, bgFallback))
        val fg = MaterialColors.getColor(view, fgAttr, ContextCompat.getColor(context, fgFallback))
        val bgDrawable = (view.background?.mutate() as? GradientDrawable) ?: GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * context.resources.displayMetrics.density
        }
        bgDrawable.setColor(bg)
        view.background = bgDrawable
        view.setTextColor(fg)
    }

    override fun getItemCount(): Int {
        return strategies.size
    }

    fun updateStrategy(strategy: StrategyResult) {
        val position = strategies.indexOfFirst { it === strategy }
        if (position != -1) notifyItemChanged(position, "progress")
    }

    @SuppressLint("NotifyDataSetChanged")
    fun setTestingState(testing: Boolean) {
        if (isTesting == testing) return
        isTesting = testing
        notifyDataSetChanged()
    }

    @SuppressLint("NotifyDataSetChanged")
    fun updateStrategies(newStrategies: List<StrategyResult>) {
        strategies.clear()

        val sorted = newStrategies.sortedWith(compareByDescending<StrategyResult> { it.isCompleted }
            .thenByDescending { it.successPercentage }
            .thenByDescending { it.successCount }
            .thenBy { if (it.avgLatencyMs > 0) it.avgLatencyMs else Long.MAX_VALUE })

        strategies.addAll(sorted)
        notifyDataSetChanged()
    }

    private fun formatProgressText(strategy: StrategyResult): String =
        if (strategy.avgLatencyMs > 0) {
            "${strategy.successCount}/${strategy.totalRequests} · ${strategy.avgLatencyMs}ms"
        } else {
            "${strategy.successCount}/${strategy.totalRequests}"
        }

    private fun showCommandMenu(command: String) {
        val menuItems = arrayOf(
            context.getString(R.string.cmd_history_apply),
            context.getString(R.string.cmd_history_copy)
        )

        AlertDialog.Builder(context)
            .setTitle(context.getString(R.string.cmd_history_menu))
            .setItems(menuItems) { _, which ->
                when (which) {
                    0 -> onApply(command)
                    1 -> ClipboardUtils.copy(context, command, "command")
                }
            }
            .show()
    }
}
