package ps.mgtik.hotspot.data.userman

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.core.network.PageMode
import ps.mgtik.hotspot.core.network.PageWindow
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import java.util.concurrent.atomic.AtomicInteger

/** الترقيم المحلي: صفحة أولى بقراءة واحدة، استكمال بلا طلبات، وانتهاء المؤشر عند الإبطال (لا ترقيم من الراوتر). */
class ReadPagingTest {
    private var clock = 1_000L
    private fun coordinator(cfg: ReadSchedulerConfig = ReadSchedulerConfig()) =
        RouterReadCoordinator(CoroutineScope(SupervisorJob() + Dispatchers.Default), cfg) { clock }

    private val all = (1..120).toList()
    private fun ok(p: AppResult<ReadPage<Int>>) = (p as AppResult.Success).data

    @Test fun first_page_reads_once_then_scrolling_costs_no_router_requests() = runBlocking {
        val c = coordinator(); val calls = AtomicInteger()
        suspend fun page(t: PageToken?) = c.readPage("r|userslist", 10_000, 50, t) { calls.incrementAndGet(); AppResult.Success(all) }
        val p1 = ok(page(null))
        assertEquals((1..50).toList(), p1.items); assertTrue(p1.hasMore); assertEquals(120, p1.total); assertEquals(PageMode.LOCAL_WINDOW, p1.mode)
        val p2 = ok(page(p1.next)); assertEquals((51..100).toList(), p2.items); assertTrue(p2.fromCache)
        val p3 = ok(page(p2.next)); assertEquals((101..120).toList(), p3.items)
        assertFalse(p3.hasMore); assertNull(p3.next)         // انتهاء البيانات
        assertEquals(1, calls.get())
        assertEquals(120, c.stats()["userslist"]?.lastRows)
    }

    @Test fun repeated_end_of_list_requests_do_not_refetch_or_duplicate_rows() = runBlocking {
        val c = coordinator(); val calls = AtomicInteger()
        suspend fun page(t: PageToken?) = c.readPage("r|userslist", 10_000, 100, t) { calls.incrementAndGet(); AppResult.Success(all) }
        val p1 = ok(page(null)); val p2 = ok(page(p1.next))
        val again = ok(page(p1.next))                        // نفس المؤشر مرتين (وصول متتابع لنهاية القائمة)
        assertEquals(p2.items, again.items); assertEquals(1, calls.get())
        assertEquals(all, (p1.items + p2.items))
    }

    @Test fun concurrent_first_pages_share_one_fetch() = runBlocking {
        val c = coordinator(); val calls = AtomicInteger(); val gate = CompletableDeferred<Unit>()
        val a = async { c.readPage("r|userslist", 10_000, 50) { calls.incrementAndGet(); gate.await(); AppResult.Success(all) } }
        val b = async { c.readPage("r|userslist", 10_000, 50) { calls.incrementAndGet(); gate.await(); AppResult.Success(all) } }
        delay(100); gate.complete(Unit)
        assertEquals(ok(a.await()).items, ok(b.await()).items); assertEquals(1, calls.get())
    }

    @Test fun a_write_during_scrolling_expires_the_cursor_instead_of_mixing_snapshots() = runBlocking {
        val c = coordinator(); val calls = AtomicInteger()
        val p1 = ok(c.readPage("r|userslist", 10_000, 50, null) { calls.incrementAndGet(); AppResult.Success(all) })
        c.invalidatePrefix("r|")
        val r = c.readPage<Int>("r|userslist", 10_000, 50, p1.next) { AppResult.Success(all) }
        assertEquals(ReadErrors.PAGE_CURSOR_EXPIRED, (r as AppResult.Error).error.code); assertTrue(r.error.retryable)
        assertEquals(1, calls.get())                         // التحقق من المؤشر لم يلمس الراوتر
        val restart = ok(c.readPage("r|userslist", 10_000, 50, null) { calls.incrementAndGet(); AppResult.Success(all.drop(1)) })
        assertEquals(2, calls.get()); assertEquals(119, restart.total)
    }

    @Test fun cursor_from_an_older_snapshot_is_rejected_after_a_forced_refresh() = runBlocking {
        val c = coordinator()
        val p1 = ok(c.readPage("r|userslist", 10_000, 50, null) { AppResult.Success(all) })
        ok(c.readPage("r|userslist", 10_000, 50, null, force = true) { AppResult.Success(all) })
        val r = c.readPage<Int>("r|userslist", 10_000, 50, p1.next) { AppResult.Success(all) }
        assertEquals(ReadErrors.PAGE_CURSOR_EXPIRED, (r as AppResult.Error).error.code)
    }

    @Test fun snapshot_older_than_the_page_window_expires() = runBlocking {
        val c = coordinator(ReadSchedulerConfig(pageSnapshotMaxAgeMs = 60_000))
        val p1 = ok(c.readPage("r|userslist", 10_000, 50, null) { AppResult.Success(all) })
        clock += 61_000
        assertTrue(c.readPage<Int>("r|userslist", 10_000, 50, p1.next) { AppResult.Success(all) } is AppResult.Error)
    }

    @Test fun connection_loss_on_the_first_page_returns_the_error_and_keeps_nothing_stale_as_fresh() = runBlocking {
        val c = coordinator(ReadSchedulerConfig(retryBaseMs = 1))
        val good = ok(c.readPage("r|userslist", 10_000, 50, null) { AppResult.Success(all) })
        c.invalidatePrefix("r|")
        val failed = c.readPage<Int>("r|userslist", 10_000, 50, null) { AppResult.Error(ApiError.networkUnavailable()) }
        assertTrue(failed is AppResult.Error)
        // العرض القديم متاح صراحةً عبر peek (بعلامة Stale) ولا يُقدَّم من readPage كنتيجة حديثة
        assertEquals(120, c.peek<List<Int>>("r|userslist")?.data?.size); assertFalse(c.info("r|userslist")!!.fresh)
        // وبعد عودة الاتصال تعمل القراءة من جديد
        assertTrue(c.readPage("r|userslist", 10_000, 50, null) { AppResult.Success(all) } is AppResult.Success)
        assertTrue(good.items.isNotEmpty())
    }

    @Test fun page_window_bounds() {
        assertTrue(PageWindow.slice(emptyList<Int>(), 0, 50).items.isEmpty())
        assertNull(PageWindow.slice(emptyList<Int>(), 0, 50).nextOffset)
        assertEquals(listOf(1, 2, 3), PageWindow.slice(all, 0, 3).items); assertEquals(3, PageWindow.slice(all, 0, 3).nextOffset)
        assertTrue(PageWindow.slice(all, 999, 10).items.isEmpty()); assertNull(PageWindow.slice(all, 999, 10).nextOffset)
        assertTrue(PageWindow.slice(all, -5, 2).items == listOf(1, 2))
        // الحد الأقصى للنتائج يقصّ القائمة: لا «يوجد المزيد» بعده
        val capped = PageWindow.slice(all, 0, 50, maxRows = 50); assertEquals(50, capped.items.size); assertNull(capped.nextOffset)
        assertEquals(10, PageWindow.slice(all, 0, 50, maxRows = 10).items.size)
        assertEquals(PageWindow.MAX_PAGE_SIZE, PageWindow.slice((1..1000).toList(), 0, 10_000).items.size)
    }
}
