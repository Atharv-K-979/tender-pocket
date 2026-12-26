package com.tenderpocket.utils;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class TenderDocumentChecklistTest {

    @Test
    void theListHasThe43DocumentsOfTheSheetWithDistinctKeys() {
        assertEquals(43, TenderDocumentChecklist.ITEMS.size());
        assertEquals("Experience (Past supplies statement and PO copies)", TenderDocumentChecklist.ITEMS.get(0).name());
        assertEquals("Others", TenderDocumentChecklist.ITEMS.get(42).name());
        assertEquals(43, new HashSet<>(TenderDocumentChecklist.ITEMS.stream().map(TenderDocumentChecklist.Item::key).toList()).size());
        assertEquals(43, new HashSet<>(TenderDocumentChecklist.ITEMS.stream().map(TenderDocumentChecklist.Item::name).toList()).size());
    }

    @Test
    void nothingStoredMeansNothingAnswered() {
        assertTrue(TenderDocumentChecklist.answers(null).isEmpty());
        assertTrue(TenderDocumentChecklist.answers("").isEmpty());
        assertTrue(TenderDocumentChecklist.answers("not json").isEmpty());
        assertFalse(TenderDocumentChecklist.isComplete(null));
        assertEquals(43, TenderDocumentChecklist.unanswered(null).size());
    }

    @Test
    void yesToAllAndNoToAllAreComplete() {
        assertTrue(TenderDocumentChecklist.isComplete(TenderDocumentChecklist.allAnswered("Yes")));
        assertTrue(TenderDocumentChecklist.isComplete(TenderDocumentChecklist.allAnswered("No")));
        assertEquals("43 of 43 answered: 0 Yes, 43 No", TenderDocumentChecklist.summary(TenderDocumentChecklist.allAnswered("No")));
    }

    @Test
    void aPartlyFilledChecklistIsNotComplete() {
        Map<String, Object> answers = new LinkedHashMap<>();
        answers.put("pan_card", "Yes");
        answers.put("others", "No");
        answers.put("bid_form", "");   // not answered yet
        answers.put("itr", null);      // not answered yet
        String stored = TenderDocumentChecklist.toStored(answers);

        assertEquals(Map.of("pan_card", "Yes", "others", "No"), TenderDocumentChecklist.answers(stored));
        assertFalse(TenderDocumentChecklist.isComplete(stored));
        assertEquals(41, TenderDocumentChecklist.unanswered(stored).size());
        assertEquals("2 of 43 answered: 1 Yes, 1 No", TenderDocumentChecklist.summary(stored));
        assertTrue(TenderDocumentChecklist.notCompleteMessage(stored).contains("41 of 43"));
    }

    @Test
    void answersAreAcceptedAsAnObjectOrAsJsonText() {
        String fromText = TenderDocumentChecklist.toStored("{\"pan_card\":\"Yes\",\"gst_registration\":\"No\"}");
        assertEquals(Map.of("pan_card", "Yes", "gst_registration", "No"), TenderDocumentChecklist.answers(fromText));
        assertTrue(TenderDocumentChecklist.answers(TenderDocumentChecklist.toStored(null)).isEmpty());
    }

    @Test
    void anythingButYesOrNoIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> TenderDocumentChecklist.toStored(Map.of("pan_card", "Maybe")));
        assertThrows(IllegalArgumentException.class, () -> TenderDocumentChecklist.toStored(Map.of("pan_card", true)));
        assertThrows(IllegalArgumentException.class, () -> TenderDocumentChecklist.toStored(Map.of("passport", "Yes")));
        assertThrows(IllegalArgumentException.class, () -> TenderDocumentChecklist.toStored("not json"));
        assertThrows(IllegalArgumentException.class, () -> TenderDocumentChecklist.toStored(List.of("Yes")));
    }

    /** The screen has its own copy of the list; both must hold the same documents in the same order. */
    @Test
    void theScreenShowsTheSameList() throws Exception {
        Path frontendList = Path.of("..", "frontend", "src", "lib", "documentChecklist.ts");
        assumeTrue(Files.exists(frontendList), "frontend sources are not next to the backend here");

        List<String> onScreen = new ArrayList<>();
        Matcher item = Pattern.compile("\\{ key: '([^']+)', name: '([^']+)' \\}")
                .matcher(Files.readString(frontendList, StandardCharsets.UTF_8));
        while (item.find()) {
            onScreen.add(item.group(1) + "|" + item.group(2));
        }

        assertEquals(TenderDocumentChecklist.ITEMS.stream().map(i -> i.key() + "|" + i.name()).toList(), onScreen);
    }
}
