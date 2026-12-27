package com.tenderpocket.services;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tenderpocket.repositories.TenderCorrigendumCheckRepository;
import com.tenderpocket.repositories.TenderCorrigendumCheckRepository.Candidate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

import static com.tenderpocket.services.GemCorrigendumPageTest.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** In each sync the tenders on GeM are looked up for corrigenda. */
class GemCorrigendumLookupTest {

    private static final String BOT_CHECK = "<html><script src=\"/TSPD/08a?type=10\"></script>Please enable JavaScript</html>";

    private final GeMScraperService scraper = Mockito.spy(new GeMScraperService());
    private final TenderCorrigendumCheckRepository checks = mock(TenderCorrigendumCheckRepository.class);
    private final TenderCorrigendumService corrigenda = mock(TenderCorrigendumService.class);
    private final Map<String, String> popups = new HashMap<>();
    private final List<String> asked = new ArrayList<>();

    private static String day(int plus) { return LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(plus) + " 17:00:00"; }

    private static Candidate tender(String id, String due) {
        return new Candidate() {
            public String getId() { return id; }
            public String getRefNo() { return "GEM/2026/B/" + id; }
            public String getOriginalUrl() { return "https://bidplus.gem.gov.in/showbidDocument/" + id; }
            public String getDueDate() { return due; }
            public String getMisExecutive() { return "exec1"; }
        };
    }

    @BeforeEach
    void setUp() throws Exception {
        ReflectionTestUtils.setField(scraper, "requestPauseMs", 0L);
        ReflectionTestUtils.setField(scraper, "corrigendumChecksPerSync", 50);
        ReflectionTestUtils.setField(scraper, "corrigendumService", corrigenda);
        ReflectionTestUtils.setField(scraper, "corrigendumCheckRepository", checks);
        doAnswer(i -> { asked.add(i.getArgument(0)); return popups.getOrDefault(i.<String>getArgument(0), "0"); })
                .when(scraper).fetchCorrigendumPopup(anyString());
        doReturn(new ObjectMapper().readTree("[{\"b_bid_number\":[\"GEM/2026/B/1\"],\"b_total_quantity\":[12]}]"))
                .when(scraper).searchKeywordWithRetry(anyString(), anyInt());
    }

    @Test
    void storesWhatIsNewWithItsDocumentAndQuantity() throws Exception {
        when(checks.findAssignedOnGem()).thenReturn(List.of(tender("1", day(5)), tender("2", day(5))));
        popups.put("1", popup(row("4858095", "2026-12-15 16:49:51", DOCUMENT)));
        doReturn("%PDF-1.4".getBytes()).when(scraper).downloadCorrigendum(anyString());
        when(corrigenda.recordFromGem(any(), any(), any(), any(), any())).thenReturn(1);

        assertEquals(1, scraper.checkAssignedCorrigenda());
        verify(corrigenda).recordFromGem(eq("1"), argThat(l -> l.size() == 1), argThat(m -> m.containsKey("4858095")), eq(12), anyString());
        verify(corrigenda).markChecked("1", true);
        verify(corrigenda).markChecked("2", true);
        verify(corrigenda, never()).recordFromGem(eq("2"), any(), any(), any(), any());
    }

    @Test
    void nothingNewIsNotStoredOrDownloadedAgain() throws Exception {
        when(checks.findAssignedOnGem()).thenReturn(List.of(tender("1", day(5))));
        popups.put("1", popup(row("4858095", "2026-12-15 16:49:51", DOCUMENT)));
        when(corrigenda.knownOnGem("1")).thenReturn(Map.of("4858095", true));
        assertEquals(0, scraper.checkAssignedCorrigenda());
        verify(scraper, never()).downloadCorrigendum(anyString());
        verify(corrigenda, never()).recordFromGem(any(), any(), any(), any(), any());
    }

    @Test
    void stopsWhenGemDoesNotAnswerAndNeverTakesThatForNoCorrigendum() throws Exception {
        List<Candidate> five = new ArrayList<>();
        for (int i = 1; i <= 5; i++) { five.add(tender("" + i, day(5))); popups.put("" + i, BOT_CHECK); }
        when(checks.findAssignedOnGem()).thenReturn(five);
        assertEquals(0, scraper.checkAssignedCorrigenda());
        assertEquals(List.of("1", "1", "2", "2", "3", "3"), asked, "each one tried twice, then stopped");
        verify(corrigenda, never()).markChecked(anyString(), eq(true));
    }

    @Test
    void aLinkWithoutBidNumberIsNotedAsTriedSoItCannotBlockTheOthers() throws Exception {
        Candidate odd = new Candidate() {
            public String getId() { return "9"; }
            public String getRefNo() { return "GEM/2026/B/9"; }
            public String getOriginalUrl() { return "https://bidplus.gem.gov.in/showbidDocument/print"; }
            public String getDueDate() { return day(5); }
            public String getMisExecutive() { return "exec1"; }
        };
        when(checks.findAssignedOnGem()).thenReturn(List.of(odd, tender("2", day(5))));
        scraper.checkAssignedCorrigenda();
        assertEquals(List.of("2"), asked);
        verify(corrigenda).markChecked("9", false);
        verify(corrigenda).markChecked("2", true);
    }

    @Test
    void oldTendersAreLeftOutAndTheLookupCanBeTurnedOff() throws Exception {
        when(checks.findAssignedOnGem()).thenReturn(List.of(tender("1", day(-40)), tender("2", day(-3))));
        when(checks.findUnassignedOnGem(anyString(), anyString(), any())).thenReturn(List.of(tender("3", day(2))));
        scraper.checkAssignedCorrigenda();
        assertEquals(List.of("2"), asked);
        scraper.checkUnassignedCorrigenda();
        assertEquals(List.of("2", "3"), asked);
        ReflectionTestUtils.setField(scraper, "corrigendumChecksPerSync", 0);
        scraper.checkUnassignedCorrigenda();
        assertEquals(2, asked.size());
        ReflectionTestUtils.setField(scraper, "corrigendumChecksPerSync", -1);
        scraper.checkAssignedCorrigenda();
        assertEquals(2, asked.size());
    }

    @Test
    void assignedTendersAreLookedUpBeforeTheLongSearchAndTheOthersAfterIt() throws Exception {
        List<String> order = new ArrayList<>();
        doAnswer(i -> { order.add("assigned"); return 0; }).when(scraper).checkAssignedCorrigenda();
        doAnswer(i -> { order.add("search"); return 0; }).when(scraper).runSync(any(), any(), any(), any(), anyInt(), anyBoolean(), anyBoolean());
        doReturn(0).when(scraper).linkTendersToGem(anyInt());
        doAnswer(i -> { order.add("unassigned"); return 0; }).when(scraper).checkUnassignedCorrigenda();
        scraper.syncTenders(false, null);
        assertEquals(List.of("assigned", "search", "unassigned"), order);
    }
}
