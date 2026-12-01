package oolong.client.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import oolong.client.arch.query.QueryClient
import oolong.client.data.forum.FollowedForums
import oolong.client.data.forum.ForumCursor
import oolong.client.data.forum.ForumRepository
import oolong.client.data.forum.HomeRepository
import oolong.client.data.forum.VideoThreadFilter
import oolong.client.data.history.HistoryOwner
import oolong.client.data.store.ThreadStoreRepository
import oolong.client.data.thread.ThreadCursor
import oolong.client.data.thread.ThreadQuery
import oolong.client.data.thread.ThreadRepository
import oolong.client.database.AppDatabase
import oolong.client.model.FollowedForum
import oolong.client.model.ForumDetail
import oolong.client.model.ForumSummary
import oolong.client.model.ForumTab
import oolong.client.model.ThreadDetail
import oolong.client.model.ThreadSummary
import oolong.client.model.User
import oolong.client.ui.main.explore.ThreadPeekViewModel
import oolong.core.network.forum.ForumRemoteDataSource
import oolong.core.network.forum.LikeForumResponse
import oolong.core.network.forum.LikeRemoteDataSource
import oolong.core.network.identity.Session
import oolong.core.network.identity.SessionProvider
import oolong.core.network.post.PostRemoteDataSource
import oolong.core.network.protos.Anti
import oolong.core.network.protos.Page as ProtoPage
import oolong.core.network.protos.SimpleForum
import oolong.core.network.protos.ThreadInfo
import oolong.core.network.protos.User as ProtoUser
import oolong.core.network.protos.frsPage.ForumInfo
import oolong.core.network.protos.frsPage.FrsPageResponseData
import oolong.core.network.protos.pbPage.PbPageResponseData
import oolong.core.network.sign.SignRemoteDataSource
import oolong.core.network.thread.ThreadRemoteDataSource
import oolong.core.network.thread.ThreadStoreResponse
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class GuestRepositoryRoutingTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val guestDb = Room.inMemoryDatabaseBuilder(context, LocalGuestDatabase::class.java)
        .allowMainThreadQueries()
        .setQueryExecutor { it.run() }
        .setTransactionExecutor { it.run() }
        .build()
    private val appDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
        .allowMainThreadQueries()
        .build()

    private val localForumStore = LocalForumStore(guestDb.guestFollowedForumDao())
    private val localThreadStore = LocalThreadStore(guestDb.guestStoredThreadDao())

    private var currentSession: Session? = null
    private val sessionProvider = SessionProvider { currentSession }
    private val loggedInSession = Session(
        uid = "123",
        name = "tester",
        bduss = "bduss",
        stoken = "stoken",
        tbs = "tbs",
        zid = null,
    )

    @After
    fun tearDown() {
        guestDb.close()
        appDb.close()
    }

    @Test
    fun `HomeRepository observes local forums and unfollows locally when guest`() = runBlocking {
        val likeRemote = mockk<LikeRemoteDataSource>(relaxed = true)
        val uidFlow = MutableStateFlow("")
        val repo = HomeRepository(
            likeRemote = likeRemote,
            followed = FollowedForums(likeRemote, Dispatchers.Unconfined, QueryClient(CoroutineScope(Dispatchers.Unconfined))),
            topForumDao = appDb.topForumDao(),
            historyDao = appDb.historyDao(),
            historyOwner = object : HistoryOwner {
                override val uid = uidFlow
            },
            io = Dispatchers.Unconfined,
            localForums = localForumStore,
        )

        localForumStore.follow(forumId = 10L, name = "访客吧", avatar = "a10", addedAt = 100L)
        repo.pin(10L)

        val observed = repo.followedForums("").first().data
        assertEquals(listOf(FollowedForum(10L, "访客吧", "a10", level = 0, signedIn = false)), observed)

        repo.unfollow(observed!!.single())

        coVerify(exactly = 0) { likeRemote.unfavolike(any(), any(), any()) }
        assertTrue(repo.followedForums("").first().data.orEmpty().isEmpty())
        assertTrue(repo.pinnedForumIds.first().isEmpty())
    }

    @Test
    fun `ForumRepository routes like, unlike and liked backfill by session state`() = runBlocking {
        val forumRemote = mockk<ForumRemoteDataSource>()
        val likeRemote = mockk<LikeRemoteDataSource>(relaxed = true)
        val signRemote = mockk<SignRemoteDataSource>(relaxed = true)
        val repo = ForumRepository(
            remote = forumRemote,
            likeRemote = likeRemote,
            signRemote = signRemote,
            followed = mockk(relaxed = true),
            videoFilter = VideoThreadFilter { false },
            io = Dispatchers.Unconfined,
            emoticons = { _, _ -> },
            sessionProvider = sessionProvider,
            localForums = localForumStore,
        )

        val forum = ForumDetail(id = 52L, name = "吧名", avatar = "a52")

        // Guest mode: like writes locally without remote call
        currentSession = null
        val liked = repo.like(forum, tbs = null)
        assertTrue(liked.liked)
        assertTrue(localForumStore.isFollowed(52L))
        coVerify(exactly = 0) { likeRemote.like(any(), any(), any(), any()) }

        // Guest mode: loading frs page backfills liked = true from local store (both quick header and full page)
        coEvery {
            forumRemote.page("吧名", any(), any(), 1, 1, any(), any(), any(), any(), any())
        } returns FrsPageResponseData(
            forum = ForumInfo(id = 52L, name = "吧名", avatar = "a52", is_like = 0),
            page = ProtoPage(has_more = 0),
            anti = Anti(tbs = ""),
        )
        val page = repo.threads("吧名", 0L, ForumTab.Latest, ForumCursor.FrsPage(1))
        assertTrue(page.forum!!.liked)
        var quickForum: ForumDetail? = null
        val openedPage = repo.threads("吧名", 0L, ForumTab.Latest, ForumCursor.FrsPage(1), opening = true) {
            quickForum = it
        }
        assertTrue(quickForum!!.liked)
        assertTrue(openedPage.forum!!.liked)

        // Guest mode: unlike removes locally without remote call
        val unliked = repo.unlike(liked, tbs = null)
        assertFalse(unliked.liked)
        assertFalse(localForumStore.isFollowed(52L))
        coVerify(exactly = 0) { likeRemote.unfavolike(any(), any(), any()) }

        // Logged-in mode: like delegates to remote
        currentSession = loggedInSession
        coEvery { likeRemote.like(52L, "吧名", false, "tbs") } returns LikeForumResponse()
        repo.like(forum, tbs = "tbs")
        coVerify(exactly = 1) { likeRemote.like(52L, "吧名", false, "tbs") }
    }

    @Test
    fun `ThreadStoreRepository and ThreadRepository route by session state`() = runBlocking {
        val threadRemote = mockk<ThreadRemoteDataSource>(relaxed = true)
        val postRemote = mockk<PostRemoteDataSource>(relaxed = true)
        val storeRepo = ThreadStoreRepository(
            remote = threadRemote,
            io = Dispatchers.Unconfined,
            sessionProvider = sessionProvider,
            localThreads = localThreadStore,
        )
        val threadRepo = ThreadRepository(
            remote = threadRemote,
            postRemote = postRemote,
            emoticons = { _, _ -> },
            io = Dispatchers.Unconfined,
            client = QueryClient(CoroutineScope(Dispatchers.Unconfined)),
            sessionProvider = sessionProvider,
            localThreads = localThreadStore,
        )

        val detail = ThreadDetail(
            summary = ThreadSummary(
                id = 9000L,
                title = "访客收藏帖",
                author = User(id = 10L, name = "lz", nameShow = "楼主", portrait = "p10"),
                forum = ForumSummary(id = 52L, name = "吧名", avatar = "a52"),
                createTime = 0L,
                abstract = "",
                firstPostId = 1L,
            ),
            storeMarkPostId = null,
        )

        // Guest mode: addStore writes locally without remote call
        currentSession = null
        threadRepo.addStore(9000L, markPostId = 31L, thread = detail, markFloor = 3)
        coVerify(exactly = 0) { threadRemote.addStore(any(), any()) }

        // Guest mode: ThreadStoreRepository reads from local store
        val guestPage = storeRepo.page(0)
        assertEquals(1, guestPage.items.size)
        assertEquals(9000L, guestPage.items.single().threadId)
        assertEquals(31L, guestPage.items.single().markPostId)
        assertFalse(guestPage.items.single().hasUpdate)
        coVerify(exactly = 0) { threadRemote.threadStore(any()) }

        // Guest mode: ThreadRepository.page backfills storeMarkPostId from local store
        coEvery {
            threadRemote.page(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns PbPageResponseData(
            thread = ThreadInfo(
                id = 9000L,
                title = "访客收藏帖",
                author = ProtoUser(id = 10L, name = "lz", nameShow = "楼主", portrait = "p10"),
                collectStatus = 0,
            ),
            forum = SimpleForum(id = 52L, name = "吧名", avatar = "a52"),
            page = ProtoPage(current_page = 1, new_total_page = 1),
            anti = Anti(tbs = ""),
            user = ProtoUser(is_login = 0),
        )
        val loaded = threadRepo.page(ThreadQuery(9000L), ThreadCursor.Number(0))
        assertEquals(31L, loaded.thread.storeMarkPostId)

        // Guest mode: removeStore deletes locally without remote call
        threadRepo.removeStore(9000L, forumId = 52L, tbs = null)
        assertNull(localThreadStore.markPostId(9000L))
        coVerify(exactly = 0) { threadRemote.removeStore(any(), any(), any()) }

        // Logged-in mode: addStore / threadStore / removeStore call remote APIs
        currentSession = loggedInSession
        coEvery { threadRemote.threadStore(0) } returns ThreadStoreResponse()
        threadRepo.addStore(9000L, markPostId = 45L, thread = detail, markFloor = 5)
        storeRepo.page(0)
        storeRepo.remove(9000L)
        coVerify(exactly = 1) { threadRemote.addStore(9000L, 45L) }
        coVerify(exactly = 1) { threadRemote.threadStore(0) }
        coVerify(exactly = 1) { threadRemote.removeStore(9000L, null) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `ThreadPeekViewModel store saves thread title and author locally for guests`() = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            val threadRemote = mockk<ThreadRemoteDataSource>(relaxed = true)
            val postRemote = mockk<PostRemoteDataSource>(relaxed = true)
            val threadRepo = ThreadRepository(
                remote = threadRemote,
                postRemote = postRemote,
                emoticons = { _, _ -> },
                io = Dispatchers.Unconfined,
                client = QueryClient(CoroutineScope(Dispatchers.Unconfined)),
                sessionProvider = sessionProvider,
                localThreads = localThreadStore,
            )
            val peekViewModel = ThreadPeekViewModel(
                repository = threadRepo,
                messages = mockk(relaxed = true),
            )

            currentSession = null
            val summary = ThreadSummary(
                id = 7777L,
                forum = ForumSummary(id = 52L, name = "吧名", avatar = "a52"),
                title = "长按菜单收藏的帖子",
                author = User(id = 88L, name = "peek_user", nameShow = "列表作者", portrait = "p88"),
                createTime = 0L,
                abstract = "摘要",
                firstPostId = 777701L,
            )

            peekViewModel.store(summary)

            coVerify(exactly = 0) { threadRemote.addStore(any(), any()) }
            val saved = localThreadStore.page(0).items.single()
            assertEquals(7777L, saved.threadId)
            assertEquals("长按菜单收藏的帖子", saved.title)
            assertEquals(User(id = 88L, name = "peek_user", nameShow = "列表作者", portrait = "p88"), saved.author)
            assertEquals(777701L, saved.markPostId)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
