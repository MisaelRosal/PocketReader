package com.rosales.pocketreader.ui.statistics

import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.doOnLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.kizitonwose.calendar.core.CalendarDay
import com.kizitonwose.calendar.core.DayPosition
import com.kizitonwose.calendar.view.MonthDayBinder
import com.kizitonwose.calendar.view.ViewContainer
import com.rosales.pocketreader.R
import com.rosales.pocketreader.data.local.AppDatabase
import com.rosales.pocketreader.databinding.FragmentStatisticsBinding
import com.rosales.pocketreader.databinding.ItemCalendarDayBinding
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.TextStyle
import java.util.Locale

class StatisticsFragment : Fragment() {

    private var _binding: FragmentStatisticsBinding? = null
    private val binding get() = _binding!!
    private val activeReadingDays = mutableSetOf<LocalDate>()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentStatisticsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Los insets ya los aplica MainActivity sobre la raíz; aquí no se reaplican para no duplicar márgenes.

        setupCalendar()
        loadStatistics()
    }

    private fun setupCalendar() {
        val currentMonth = YearMonth.now()
        val startMonth = currentMonth.minusMonths(12)
        val endMonth = currentMonth.plusMonths(1)

        binding.calendarView.dayBinder = object : MonthDayBinder<DayViewContainer> {
            override fun create(view: View) = DayViewContainer(view)

            override fun bind(container: DayViewContainer, data: CalendarDay) {
                container.textView.text = data.date.dayOfMonth.toString()

                if (data.position == DayPosition.MonthDate) {
                    container.textView.visibility = View.VISIBLE
                    if (data.date == LocalDate.now() || activeReadingDays.contains(data.date)) {
                        container.textView.setBackgroundResource(R.drawable.bg_day_active)
                    } else {
                        container.textView.background = null
                    }
                } else {
                    container.textView.visibility = View.INVISIBLE
                }
            }
        }
        binding.calendarView.setup(startMonth, endMonth, DayOfWeek.MONDAY)

        // scrollToMonth se pospone al primer layout para evitar un micro-lag en el frame de la transición de pestaña.
        binding.calendarView.doOnLayout {
            binding.calendarView.scrollToMonth(currentMonth)
        }

        binding.calendarView.monthScrollListener = { month ->
            val title = "${month.yearMonth.month.getDisplayName(TextStyle.FULL, Locale("es", "ES")).replaceFirstChar { it.uppercase() }} ${month.yearMonth.year}"
            binding.tvMonthYear.text = title
        }
    }

    private fun loadStatistics() {
        val db = AppDatabase.getDatabase(requireContext())

        viewLifecycleOwner.lifecycleScope.launch {
            // Las 4 consultas son independientes: se lanzan en paralelo con async y se esperan con await.
            val statsDeferred = async { db.statsDao().getAllStats().first() }
            val comicsDeferred = async { db.comicDao().getAllComics().first() }
            val totalPagesDeferred = async { db.statsDao().getTotalPagesRead().first() }
            val totalTimeDeferred = async { db.statsDao().getTotalReadingTime().first() }

            val dailyStats = statsDeferred.await()
            val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

            dailyStats.forEach { stat ->
                if (stat.pagesRead > 0 || stat.readingTimeMinutes > 0) {
                    try {
                        activeReadingDays.add(LocalDate.parse(stat.date, formatter))
                    } catch (e: DateTimeParseException) {
                        // Una fecha malformada en la base de datos no debe cerrar la app
                        Log.w("POCKET_READER", "Fecha inválida ignorada en estadísticas: ${stat.date}")
                    }
                }
            }

            binding.calendarView.notifyCalendarChanged()

            val comics = comicsDeferred.await()

            // Solo cuenta como leído un cómic abierto alguna vez (lastRead > 0); los recién importados no.
            val openedComics = comics.filter { it.lastRead > 0L }
            val finishedBooks = openedComics.count {
                it.totalPages > 0 && it.currentPage >= it.totalPages - 1
            }
            val inProgressBooks = openedComics.size - finishedBooks

            val totalPages = totalPagesDeferred.await() ?: 0
            val totalTime = totalTimeDeferred.await() ?: 0

            binding.tvStatTotalBooks.text = comics.size.toString()
            binding.tvStatFinished.text = finishedBooks.toString()
            binding.tvStatInProgress.text = inProgressBooks.toString()
            binding.tvStatPages.text = totalPages.toString()
            binding.tvStatTime.text = getString(R.string.total_time, totalTime)
            binding.tvStatStreak.text = currentStreak().toString()
        }
    }

    /** Días de lectura consecutivos terminando hoy o ayer. */
    private fun currentStreak(): Int {
        var day = LocalDate.now()
        // Si hoy todavía no se ha leído, la racha se mide desde ayer para no dejarla en cero a primera hora.
        if (!activeReadingDays.contains(day)) day = day.minusDays(1)

        var streak = 0
        while (activeReadingDays.contains(day)) {
            streak++
            day = day.minusDays(1)
        }
        return streak
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    class DayViewContainer(view: View) : ViewContainer(view) {
        val textView = ItemCalendarDayBinding.bind(view).tvDayText
    }
}
