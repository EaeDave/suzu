package xyz.eaedave.suzu.data

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** tests/ListsTest.qml.in, ported. */
@RunWith(RobolectricTestRunner::class)
class ListStoreTest : StoreTest() {
  @Test
  fun lists() {
    val l = db.lists
    val t = db.tasks
    val today = "2026-12-15"
    val missing = "00000000-0000-4000-8000-000000000000"

    // Names: trimmed, unique ignoring case; colors from the palette in turn.
    expectThrows("empty", "blank name") { l.create("  ") }
    expectThrows("at most 40", "long name") { l.create("a".repeat(41)) }
    expectThrows("expected one of", "unknown color") { l.create("x", "pink") }
    val bills = l.create("  Contas a pagar ")
    val work = l.create("Trabalho")
    expectThrows("already exists", "same name in other case") { l.create("contas A PAGAR") }
    expect(l.lists().joinToString("|") { it.name + ":" + it.color } == "Contas a pagar:red|Trabalho:yellow", "lists in order with the next free color: " + l.lists())
    l.setColor(work, "cyan")
    l.create("Casa")
    expect(l.lists()[2].color == "yellow", "a freed color is taken next")
    val home = l.lists()[2].id
    l.rename(home, "Casa e família")
    expectThrows("already exists", "rename onto another list") { l.rename(home, "trabalho") }
    l.rename(home, "CASA E FAMÍLIA")
    expect(l.lists()[2].name == "CASA E FAMÍLIA", "a list can change its own name's case")

    // Tasks in lists, and the filter on a day and on the month's dots.
    expectThrows("does not exist", "a task in a missing list") { t.create("x", today, listId = missing) }
    val card = t.create("Pagar fatura", today, true, repeat = "monthly:15", time = "10:00", reminders = listOf(0), listId = bills)
    t.create("Pagar internet", today, listId = bills)
    t.create("Revisar PR", today, true, listId = work)
    t.create("Comprar lâmpada", today)
    t.create("Conta atrasada", "2026-12-10", listId = bills)
    expect(titles(t.listDay(today, today).open) == "Pagar fatura|Revisar PR|Pagar internet|Comprar lâmpada", "no filter lists every task")
    val billsDay = t.listDay(today, today, bills)
    expect(titles(billsDay.open) == "Pagar fatura|Pagar internet" && titles(billsDay.overdue) == "Conta atrasada", "a list filter narrows the day and the overdue ones")
    expect(titles(t.listDay(today, today, TaskStore.NO_LIST).open) == "Comprar lâmpada", "No list shows the tasks in none")
    val marks = t.monthMarks("2026-11-29", "2027-01-09", today)
    expect(marks[today]!!.count == 4 && marks[today]!!.lists == listOf(bills, work, bills, null), "dots carry each task's list, by priority: " + marks[today])
    var billMarks = t.monthMarks("2026-11-29", "2027-01-09", today, bills)
    expect(billMarks[today]!!.count == 2 && billMarks["2026-12-10"]!!.count == 1, "dots follow the filter")
    // Filtering a list also shows its done tasks on their due day; Won't Do never.
    val paid = t.create("Luz paga", "2026-12-05", listId = bills)
    t.setDone(paid, true)
    val skippedBill = t.create("Pulada", "2026-12-06", listId = bills)
    t.setWontDo(skippedBill)
    billMarks = t.monthMarks("2026-11-29", "2027-01-09", today, bills)
    expect(billMarks["2026-12-05"]!!.count == 0 && billMarks["2026-12-05"]!!.doneLists == listOf(bills), "a filtered list shows its done task")
    expect(!billMarks["2026-12-05"]!!.overdue, "a past day with only done tasks is not late")
    expect(billMarks["2026-12-06"] == null, "won't do leaves no dot")
    expect(t.monthMarks("2026-11-29", "2027-01-09", today)["2026-12-05"] == null, "All tasks shows only what is left")
    val lateToo = t.create("Atrasada também", "2026-12-05", listId = bills)
    billMarks = t.monthMarks("2026-11-29", "2027-01-09", today, bills)
    expect(billMarks["2026-12-05"]!!.count == 1 && billMarks["2026-12-05"]!!.overdue, "an open one still makes the day late")
    t.remove(lateToo)
    t.remove(paid)
    t.remove(skippedBill)
    expect(l.lists()[0].open == 3, "a list counts its open tasks")

    // A repeating task's done copy stays in its list; editing moves it.
    t.setDone(card, true)
    expect(t.listDay(today, today, bills).done.count { it.title == "Pagar fatura" } == 1, "the done copy keeps the list")
    t.update(card, listId = work)
    expect(t.find(card).listId == work, "editing changes the list")
    t.update(card, listId = "")
    expect(t.find(card).listId == null, "and can clear it")
    expectThrows("does not exist", "editing into a missing list") { t.update(card, listId = missing) }

    // Deleting a list keeps its tasks, in no list; the list stays as a mark.
    l.remove(bills, "2026-12-15T09:00:00.000Z")
    expect(l.lists().size == 2, "the list goes")
    val freed = t.listDay(today, today, TaskStore.NO_LIST).open.filter { it.title == "Pagar internet" }
    expect(freed.size == 1, "its tasks stay, in no list")
    val listMark = db.read { it.first("SELECT deleted_at FROM lists WHERE id = ?", bills)!!["deleted_at"] }
    val taskMark = db.read { it.first("SELECT updated_at FROM tasks WHERE id = ?", freed[0].id)!!["updated_at"] }
    expect(listMark == "2026-12-15T09:00:00.000Z" && taskMark == "2026-12-15T09:00:00.000Z", "the list is marked and its freed tasks stamped")
    expectThrows("does not exist", "a deleted list takes no task") { t.update(freed[0].id, listId = bills) }
    val again = l.create("Contas a pagar")
    expect(again != bills && l.lists().size == 3, "a deleted list's name can be used again")
    l.remove(again)

    // Preferences.
    expect(l.pref("lists.filter") == null, "an unset preference reads null")
    l.setPref("lists.filter", JsonPrimitive(work))
    l.setPref("lists.expanded", JsonPrimitive(true))
    expect(l.pref("lists.filter") == JsonPrimitive(work) && l.pref("lists.expanded") == JsonPrimitive(true), "preferences read back")
  }
}
