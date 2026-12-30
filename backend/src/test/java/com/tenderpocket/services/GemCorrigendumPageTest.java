package com.tenderpocket.services;

import com.tenderpocket.services.GemCorrigendumPage.Entry;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The rows are copied from GeM's popup of real bids (December 2026). */
class GemCorrigendumPageTest {

    static String popup(String... rows) {
        return "<script type=\"text/javascript\" src=\"/TSPD/?type=18\"></script><div id=\"myModal5\" class=\"modal fade in\">"
                + "<div class=\"block_bid_no\"><p> Corrigendum Details</p></div><div class=\"col-md-12 col-xs-12\">"
                + String.join("", rows) + "<div class=\"clearfix\"></div></div><p>Disclaimer: This corrigendum has been published by the Buyer</p></div>";
    }

    static String row(String id, String at, String content) {
        return "<div class=\"well\"><div class=\"col-block\"> <span id=\"span_" + id + "\"><strong>Modified On: </strong><span>" + at
                + "</span></span></div><div class=\"col-block\" style=\"width:48% !important;\">" + content + "</div><div class=\"clearfix\"></div></div>";
    }

    static String next(String content) {
        return "<div class=\"well\"><div class=\"col-block\"><strong>&nbsp;</strong><span></span></div><div class=\"col-block\" style=\"width:48%;\">"
                + content + "</div><div class=\"clearfix\"></div></div>";
    }

    static final String DOCUMENT = "<a href=\"/bidding/bid/showcorrigendumpdf/4858095/10254713\"><span class=\"glyphicon glyphicon-download-alt\"></span> Download</a>";

    @Test
    void readsANewEndDateAndTheOpeningDateUnderIt() {
        List<Entry> entries = GemCorrigendumPage.read(popup(
                row("4829479", "2026-12-07 11:01:45", "Bid extended to <strong>2026-12-21 09:00:00</strong>"),
                next("Bid Opening Date: <strong>2026-12-22 09:00:00</strong>"),
                row("4819849", "2026-12-02 22:30:36", "Bid extended to <strong>2026-12-05 17:00:00</strong> (Auto Extension)"),
                next("Bid Opening Date: <strong>2026-12-06 17:00:00</strong> (Auto Extension)")));
        assertEquals(List.of(
                new Entry("4829479", "2026-12-07 11:01:45", "2026-12-21 09:00:00", "2026-12-22 09:00:00", false, null, null),
                new Entry("4819849", "2026-12-02 22:30:36", "2026-12-05 17:00:00", "2026-12-06 17:00:00", true, null, null)), entries);
    }

    @Test
    void readsADocumentWithoutTakingTheWordDownloadForAChange() {
        assertEquals(List.of(new Entry("4858095", "2026-12-15 16:49:51", null, null, false,
                        "/bidding/bid/showcorrigendumpdf/4858095/10254713", null)),
                GemCorrigendumPage.read(popup(row("4858095", "2026-12-15 16:49:51", DOCUMENT))));
    }

    @Test
    void keepsAChangeItDoesNotKnowAsText() {
        Entry entry = GemCorrigendumPage.read(popup(
                row("1", "2026-12-15 16:49:51", "Total Quantity: <strong>12</strong>"),
                next("Delivery place changed"))).get(0);
        assertEquals("Total Quantity: 12\nDelivery place changed", entry.otherText());
        assertNull(entry.endDate());
    }

    @Test
    void noCorrigendumIsNotTheSameAsAnAnswerThatCannotBeRead() {
        assertEquals(List.of(), GemCorrigendumPage.read("0"));
        assertEquals(List.of(), GemCorrigendumPage.read(" 0\n"));
        assertEquals(List.of(), GemCorrigendumPage.read("<p>No details available</p>"));

        assertNull(GemCorrigendumPage.read(null));
        assertNull(GemCorrigendumPage.read(""));
        assertNull(GemCorrigendumPage.read("<html><head><script src=\"/TSPD/08a?type=10\"></script></head><body>Please enable JavaScript</body></html>"));
        assertNull(GemCorrigendumPage.read("<h1>An Error Was Encountered</h1><p>The action you have requested is not allowed.</p>"));
    }
}
