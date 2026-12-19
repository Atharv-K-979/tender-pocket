package com.tenderpocket.services;

import com.tenderpocket.controllers.TenderController;
import com.tenderpocket.models.Tender;
import com.tenderpocket.repositories.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SpecificationUploadContractTest {
    @org.junit.jupiter.api.BeforeEach
    void authenticate() { authenticateAs("Tender Executive"); }

    @org.junit.jupiter.api.AfterEach
    void clearAuthentication() {
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    private void authenticateAs(String role) {
        var auth = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                "test", null, List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority(
                        "ROLE_" + role.toUpperCase(Locale.ROOT).replace(' ', '_'))));
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
    }
    @org.junit.jupiter.api.io.TempDir
    Path testHome;

    @Test
    void noProductsReturnsSuccessfulMessageWithoutRenderingOrGeneratedMetadata() throws Exception {
        String id = "compliance-no-products-" + UUID.randomUUID();
        Path directory = Path.of("public", "documents", id);
        var tender = new Tender();
        tender.setId(id); tender.setTitle("Administrative tender"); tender.setStatus("New"); tender.setOfferedModel("TEST-01");
        tender.setDownloadedDocs("[{\"filename\":\"existing.pdf\",\"local_path\":\"/existing.pdf\"}]");
        var repository = mock(TenderRepository.class);
        when(repository.findById(id)).thenReturn(Optional.of(tender));
        var controller = new TenderController();
        ReflectionTestUtils.setField(controller, "tenderProductService", productServiceFor());
        var progress = new ComplianceProgressService();
        ReflectionTestUtils.setField(controller, "tenderRepository", repository);
        ReflectionTestUtils.setField(controller, "complianceProgressService", progress);
        ReflectionTestUtils.setField(controller, "documentGeneratorService", new DocumentGeneratorService() {
            @Override public List<String[]> parseSpecificationClauses(byte[] bytes, String fileName,
                    Map<String, String> data, ConversionProgressListener listener, ComplianceConversionMetrics metrics) {
                return AISpecificationIntelligenceService.completedEmptyRows();
            }
            @Override public byte[] generateCombinedSheetPdf(Map<String, String> data, List<SpecificationSheetContent.Product> p) {
                throw new AssertionError("An empty result must not render a file");
            }
            @Override public byte[] generateCombinedSheetDocx(Map<String, String> data, List<SpecificationSheetContent.Product> p) {
                throw new AssertionError("An empty result must not render a file");
            }
            @Override public byte[] generateCombinedSheetXlsx(Map<String, String> data, List<SpecificationSheetContent.Product> p) {
                throw new AssertionError("An empty result must not render a file");
            }
        });
        try {
            var response = controller.uploadTechSpec("Tender Executive", "test", id,
                    new MockMultipartFile("file", "admin.pdf", "application/pdf", new byte[]{1}),
                    null, null, null, null, null);
            assertEquals(200, response.getStatusCode().value());
            Map<?, ?> body = (Map<?, ?>) response.getBody();
            assertEquals(true, body.get("success"));
            assertEquals(false, body.get("generated"));
            assertEquals(List.of(), body.get("products"));
            assertEquals(0, body.get("clauseCount"));
            assertNull(body.get("pdfDownloadUrl"));
            assertNull(body.get("docxDownloadUrl"));
            assertNull(body.get("xlsxDownloadUrl"));
            assertNotNull(body.get("metrics"));
            assertTrue(body.get("message").toString().contains("No products found"));
            assertEquals("COMPLETED", progress.snapshot(id).get("status"));
            assertEquals(false, progress.snapshot(id).get("generated"));
            assertTrue(tender.getDownloadedDocs().contains("/existing.pdf"));
            try (var files = Files.list(directory)) {
                assertEquals(List.of("specification.pdf"), files.map(p -> p.getFileName().toString()).toList());
            }
        } finally {
            Files.deleteIfExists(directory.resolve("specification.pdf"));
            Files.deleteIfExists(directory);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"Tender Executive", "MIS Executive"})
    void onlyThreeCombinedFilesAreGeneratedForAllProducts(String role) throws Exception {
        authenticateAs(role);
        String id = "compliance-contract-test-" + UUID.randomUUID();
        Path output = Path.of("public", "documents", id);
        Tender tender = new Tender();
        tender.setId(id); tender.setTitle("Specification"); tender.setStatus("New"); tender.setOfferedModel("TEST-01");
        tender.setDownloadedDocs("[{\"filename\":\"unrelated.pdf\",\"local_path\":\"/existing/unrelated.pdf\"}]");
        TenderRepository repository = mock(TenderRepository.class);
        when(repository.findById(id)).thenReturn(Optional.of(tender));
        var controller = new TenderController();
        ReflectionTestUtils.setField(controller, "tenderProductService", productServiceFor("Pump / Alpha|PA-01", "Pump Beta|PB-01"));
        var progress = new ComplianceProgressService();
        ReflectionTestUtils.setField(controller, "tenderRepository", repository);
        ReflectionTestUtils.setField(controller, "activityLogRepository", mock(ActivityLogRepository.class));
        ReflectionTestUtils.setField(controller, "complianceProgressService", progress);
        var renders = new java.util.concurrent.atomic.AtomicInteger();
        ReflectionTestUtils.setField(controller, "documentGeneratorService", new DocumentGeneratorService() {
            @Override
            public List<String[]> parseSpecificationClauses(byte[] input, String name, Map<String, String> data,
                                                            ConversionProgressListener listener,
                                                            ComplianceConversionMetrics metrics) {
                metrics.setDocumentCounts(2, 1);
                return List.of(
                        new String[]{"3.10", "Capacity 40 litres", "", "", "", "Pump / Alpha", "-", "PDF p. 1"},
                        new String[]{"3.10", "Capacity 40 litres", "", "", "", "Pump / Alpha", "-", "PDF p. 2"},
                        new String[]{"1.1", "Capacity 20 litres", "", "", "", "Pump Beta", "-", "PDF p. 2"});
            }
            @Override
            public byte[] generateCombinedSheetPdf(Map<String, String> data, List<SpecificationSheetContent.Product> p) {
                assertEquals(2, p.size()); renders.incrementAndGet();
                assertEquals(2, p.get(0).clauseCount(), "Keep both original source occurrences");
                assertTrue(p.stream().flatMap(product -> product.rows().stream()).noneMatch(
                        SpecificationSheetContent.Row::heading));
                return "test-pdf".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            }
            @Override
            public byte[] generateCombinedSheetDocx(Map<String, String> data, List<SpecificationSheetContent.Product> p) {
                assertEquals(2, p.size()); renders.incrementAndGet();
                return "test-docx".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            }
            @Override
            public byte[] generateCombinedSheetXlsx(Map<String, String> data, List<SpecificationSheetContent.Product> p) {
                assertEquals(2, p.size()); renders.incrementAndGet();
                return "test-xlsx".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            }
        });
        String originalHome = System.getProperty("user.home");
        try {
            System.setProperty("user.home", testHome.toString());
            var response = controller.uploadTechSpec(role, "test", id,
                    new MockMultipartFile("file", "spec.pdf", "application/pdf", new byte[]{1}),
                    null, null, null, null, null);
            assertEquals(200, response.getStatusCode().value(), String.valueOf(response.getBody()));
            Map<?, ?> body = (Map<?, ?>) response.getBody();
            List<Map<String, Object>> products = (List<Map<String, Object>>) body.get("products");
            assertEquals(2, products.size());
            assertEquals(3, body.get("clauseCount"));
            assertEquals(true, body.get("combined"));
            assertEquals(3, renders.get());
            assertEquals(products.get(0).get("pdfDownloadUrl"), products.get(1).get("pdfDownloadUrl"));
            try (var files = Files.list(output)) { assertEquals(4, files.count(), "Input plus exactly three outputs"); }
            assertEquals(products.get(0).get("pdfDownloadUrl"), body.get("pdfDownloadUrl"));
            assertEquals(products.get(0).get("docxDownloadUrl"), body.get("docxDownloadUrl"));
            assertEquals(products.get(0).get("xlsxDownloadUrl"), body.get("xlsxDownloadUrl"));
            for (Map<String, Object> product : products) {
                for (String type : List.of("pdfDownloadUrl", "docxDownloadUrl", "xlsxDownloadUrl")) {
                    String path = (String) product.get(type);
                    assertTrue(Files.isRegularFile(Path.of("public" + path)));
                    assertTrue(tender.getDownloadedDocs().contains(path));
                }
            }
            assertTrue(tender.getDownloadedDocs().contains("/existing/unrelated.pdf"));
            assertEquals(products, progress.snapshot(id).get("products"));
            assertEquals(true, progress.snapshot(id).get("combined"));
            assertNotNull(body.get("metrics"));
            assertEquals(2, ((Map<?, ?>) ((Map<?, ?>) body.get("metrics")).get("document")).get("products"));
            verify(repository).save(tender);
        } finally {
            System.setProperty("user.home", originalHome);
            // Only this test's freshly generated UUID directory is cleaned.
            if (Files.isDirectory(output)) {
                try (var files = Files.list(output)) {
                    for (Path file : files.toList()) Files.delete(file);
                }
                Files.delete(output);
            }
        }
    }

    /** A reopened step: the cleared specification is generated again without losing its clearance or newer values. */
    @Test
    void aReopenedSpecificationIsGeneratedAgainAndKeepsTheClearance() throws Exception {
        String id = "compliance-correction-" + UUID.randomUUID();
        Path output = Path.of("public", "documents", id);
        var repository = mock(TenderRepository.class);
        // Read again before saving: by then another step of the tender was corrected.
        when(repository.findById(id)).thenReturn(Optional.of(clearedTender(id, 300)), Optional.of(clearedTender(id, 350)));
        var corrections = mock(TenderCorrectionService.class);
        var controller = new TenderController();
        ReflectionTestUtils.setField(controller, "tenderProductService", productServiceFor("Pump|PA-02"));
        ReflectionTestUtils.setField(controller, "tenderRepository", repository);
        ReflectionTestUtils.setField(controller, "correctionService", corrections);
        ReflectionTestUtils.setField(controller, "activityLogRepository", mock(ActivityLogRepository.class));
        ReflectionTestUtils.setField(controller, "complianceProgressService", new ComplianceProgressService());
        ReflectionTestUtils.setField(controller, "documentGeneratorService", new DocumentGeneratorService() {
            @Override public List<String[]> parseSpecificationClauses(byte[] input, String name, Map<String, String> data,
                    ConversionProgressListener listener, ComplianceConversionMetrics metrics) {
                metrics.setDocumentCounts(1, 1);
                return List.<String[]>of(new String[]{"1.1", "Capacity 20 litres", "", "", "", "Pump", "-", "PDF p. 1"});
            }
            @Override public byte[] generateCombinedSheetPdf(Map<String, String> data, List<SpecificationSheetContent.Product> p) { return new byte[]{1}; }
            @Override public byte[] generateCombinedSheetDocx(Map<String, String> data, List<SpecificationSheetContent.Product> p) { return new byte[]{2}; }
            @Override public byte[] generateCombinedSheetXlsx(Map<String, String> data, List<SpecificationSheetContent.Product> p) { return new byte[]{3}; }
        });
        var file = new MockMultipartFile("file", "spec.pdf", "application/pdf", new byte[]{1});
        String originalHome = System.getProperty("user.home");
        try {
            System.setProperty("user.home", testHome.toString());
            when(corrections.withOwner(id, CorrectionStep.TECH_SPEC)).thenReturn(Optional.empty());
            assertEquals(409, controller.uploadTechSpec("Tender Executive", "test", id, file, null, null, null, null, null).getStatusCode().value());

            when(corrections.withOwner(id, CorrectionStep.TECH_SPEC)).thenReturn(Optional.of(new com.tenderpocket.models.TenderCorrection()));
            when(repository.findById(id)).thenReturn(Optional.of(clearedTender(id, 300)), Optional.of(clearedTender(id, 350)));
            var response = controller.uploadTechSpec("Tender Executive", "test", id, file, null, null, null, null, null);
            assertEquals(200, response.getStatusCode().value(), String.valueOf(response.getBody()));
            var saved = org.mockito.ArgumentCaptor.forClass(Tender.class);
            verify(repository).save(saved.capture());
            assertEquals("Approved", saved.getValue().getSpecVerificationStatus());
            assertEquals(350, saved.getValue().getBidQty());
            assertFalse(saved.getValue().getDownloadedDocs().contains("clearance_replacement"));
            verify(corrections).recordNewVersion(eq(id), eq(CorrectionStep.TECH_SPEC), anyInt());
        } finally {
            System.setProperty("user.home", originalHome);
            if (Files.isDirectory(output)) {
                try (var files = Files.list(output)) {
                    for (Path each : files.toList()) Files.delete(each);
                }
                Files.delete(output);
            }
        }
    }

    private static Tender clearedTender(String id, int quantity) {
        Tender tender = new Tender();
        tender.setId(id); tender.setTitle("Pump"); tender.setStatus("Participating"); tender.setBidQty(quantity);
        tender.setSpecVerificationStatus("Approved");
        tender.setDownloadedDocs("[{\"filename\":\"Combined_Technical_Data_Sheet.pdf\",\"local_path\":\"/documents/" + id
                + "/Combined_Technical_Data_Sheet.pdf\",\"source\":\"clearance_replacement\"}]");
        return tender;
    }

    @Test
    void adminBidPackPermissionStillRequiresARealTender() {
        var controller = new TenderController();
        ReflectionTestUtils.setField(controller, "tenderProductService", productServiceFor());
        var repository = mock(TenderRepository.class);
        when(repository.findById("test-tender")).thenReturn(Optional.empty());
        ReflectionTestUtils.setField(controller, "tenderRepository", repository);
        var response = controller.generateBidDocs("Tender Executive", "test", "test-tender", Map.of());
        assertEquals(404, response.getStatusCode().value());
    }

    /** Products as "name|model". With none, nothing is saved and each tender has its single default product. */
    private static TenderProductService productServiceFor(String... namesWithModels) {
        var repository = mock(com.tenderpocket.repositories.TenderProductRepository.class);
        List<com.tenderpocket.models.TenderProduct> rows = new ArrayList<>();
        for (int i = 0; i < namesWithModels.length; i++) {
            String[] parts = namesWithModels[i].split("\\|", 2);
            rows.add(new com.tenderpocket.models.TenderProduct("test", parts[0], 1, parts[1], i));
        }
        when(repository.findByTenderIdOrderByDisplayOrderAscIdAsc(anyString())).thenReturn(rows);
        var products = new TenderProductService();
        ReflectionTestUtils.setField(products, "productRepository", repository);
        return products;
    }
}
