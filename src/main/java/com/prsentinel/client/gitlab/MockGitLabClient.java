package com.prsentinel.client.gitlab;

import com.prsentinel.dto.pullrequest.FileChange;
import com.prsentinel.dto.pullrequest.FileChangeType;
import com.prsentinel.dto.pullrequest.MergeRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * In-memory {@link GitLabClient} with fixed sample merge requests. Makes no network calls.
 *
 * <p>All fixtures belong to project {@value #PROJECT_ID} ("inventory-service"):
 * <pre>
 *  IID  Jira key location                   Purpose
 *  42   branch feature/DEMO-1001-...        Happy path: 4 files (added, modified, deleted)
 *  43   title "DEMO-1002 ..."               Key only in the title
 *  44   description "Implements DEMO-1003"  Key only in the description; ticket has no acceptance criteria
 *  45   none                                No Jira ticket linked
 *  46   branch feature/DEMO-9999-...        Jira ticket does not exist
 *  47   branch DEMO-1001, title DEMO-1002   Multiple keys: branch wins
 *  48   branch feature/DEMO-1004-...        Changes ProductService (code impact analysis sample, see MockCodeSourceProvider)
 *  49   none                                Only non-Java files changed (code analysis skipped)
 *  50   branch feature/DEMO-1005-...        Adds CategoryService.addCategory; AI review sample with known gaps
 * </pre>
 *
 * <p>Active when {@code pr-sentinel.gitlab.client=mock} (the default, also used when the property is missing).
 * A real implementation will be activated with a different value, so only one GitLabClient bean ever exists.
 */
@Component
@ConditionalOnProperty(name = "pr-sentinel.gitlab.client", havingValue = "mock", matchIfMissing = true)
public class MockGitLabClient implements GitLabClient {

    public static final long PROJECT_ID = 101;

    private static final String TAG_READ_SERVICE =
            "src/main/java/com/example/inventory/service/TagReadService.java";
    private static final String EPC_DECODER =
            "src/main/java/com/example/inventory/epc/EpcDecoder.java";

    private final Map<Long, MergeRequest> mergeRequestsByIid = Map.of(
            42L, epcDecodingMergeRequest(),
            43L, ignoreEmptyTagReadsMergeRequest(),
            44L, tagReadLoggingMergeRequest(),
            45L, textUtilsRefactoringMergeRequest(),
            46L, readerHealthMergeRequest(),
            47L, epcValidationMergeRequest(),
            48L, productDiscountMergeRequest(),
            49L, documentationOnlyMergeRequest(),
            50L, categoryManagementMergeRequest());

    @Override
    public Optional<MergeRequest> findMergeRequest(long projectId, long iid) {
        if (projectId != PROJECT_ID) {
            return Optional.empty();
        }
        return Optional.ofNullable(mergeRequestsByIid.get(iid));
    }

    // ------------------------------------------------------------------ fixtures

    private static MergeRequest epcDecodingMergeRequest() {
        return new MergeRequest(
                9042, 42, PROJECT_ID,
                "Add SGTIN-96 EPC decoding for RFID tag reads",
                "Decodes EPC values from tag reads into company prefix, item reference and serial number.\n"
                        + "Replaces the legacy EPC parser.",
                "feature/DEMO-1001-epc-decoding",
                "main",
                "demo-user-a",
                List.of(
                        new FileChange(EPC_DECODER, EPC_DECODER, FileChangeType.ADDED, """
                                @@ -0,0 +1,31 @@
                                +package com.example.inventory.epc;
                                +
                                +import java.math.BigInteger;
                                +
                                +/**
                                + * Decodes SGTIN-96 EPC values read from RFID tags.
                                + */
                                +public class EpcDecoder {
                                +
                                +    private static final int SGTIN_96_HEADER = 0x30;
                                +    private static final int EPC_HEX_LENGTH = 24;
                                +
                                +    public DecodedEpc decode(String epcHex) {
                                +        if (epcHex == null || epcHex.length() != EPC_HEX_LENGTH || !epcHex.matches("[0-9A-Fa-f]+")) {
                                +            throw new IllegalArgumentException("EPC must be a 24 character hex string: " + epcHex);
                                +        }
                                +        BigInteger value = new BigInteger(epcHex, 16);
                                +        int header = value.shiftRight(88).intValue();
                                +        if (header != SGTIN_96_HEADER) {
                                +            throw new IllegalArgumentException("Unsupported EPC header: " + header);
                                +        }
                                +        // Partition 5: 24-bit company prefix, 20-bit item reference
                                +        long companyPrefix = value.shiftRight(58).and(BigInteger.valueOf(0xFFFFFFL)).longValue();
                                +        long itemReference = value.shiftRight(38).and(BigInteger.valueOf(0xFFFFFL)).longValue();
                                +        long serialNumber = value.and(BigInteger.valueOf((1L << 38) - 1)).longValue();
                                +        return new DecodedEpc(companyPrefix, itemReference, serialNumber);
                                +    }
                                +
                                +    public record DecodedEpc(long companyPrefix, long itemReference, long serialNumber) {
                                +    }
                                +}
                                """),
                        new FileChange(TAG_READ_SERVICE, TAG_READ_SERVICE, FileChangeType.MODIFIED, """
                                @@ -1,6 +1,7 @@
                                 package com.example.inventory.service;
                                \s
                                -import com.example.inventory.legacy.LegacyEpcParser;
                                +import com.example.inventory.epc.EpcDecoder;
                                +import com.example.inventory.epc.EpcDecoder.DecodedEpc;
                                 import com.example.inventory.model.TagRead;
                                 import com.example.inventory.repository.TagReadRepository;
                                \s
                                @@ -8,5 +9,7 @@ public class TagReadService {
                                     private final TagReadRepository repository;
                                +    private final EpcDecoder epcDecoder;
                                \s
                                -    public TagReadService(TagReadRepository repository) {
                                +    public TagReadService(TagReadRepository repository, EpcDecoder epcDecoder) {
                                         this.repository = repository;
                                +        this.epcDecoder = epcDecoder;
                                     }
                                @@ -14,8 +17,10 @@ public class TagReadService {
                                     public TagRead recordRead(String readerId, String epcHex) {
                                -        String productCode = LegacyEpcParser.parse(epcHex);
                                +        DecodedEpc decoded = epcDecoder.decode(epcHex);
                                         TagRead read = new TagRead();
                                         read.setReaderId(readerId);
                                         read.setEpc(epcHex);
                                -        read.setProductCode(productCode);
                                +        read.setCompanyPrefix(decoded.companyPrefix());
                                +        read.setItemReference(decoded.itemReference());
                                +        read.setSerialNumber(decoded.serialNumber());
                                         return repository.save(read);
                                     }
                                """),
                        new FileChange(
                                "src/main/java/com/example/inventory/legacy/LegacyEpcParser.java",
                                "src/main/java/com/example/inventory/legacy/LegacyEpcParser.java",
                                FileChangeType.DELETED, """
                                @@ -1,15 +0,0 @@
                                -package com.example.inventory.legacy;
                                -
                                -/**
                                - * @deprecated replaced by EpcDecoder.
                                - */
                                -@Deprecated
                                -public final class LegacyEpcParser {
                                -
                                -    private LegacyEpcParser() {
                                -    }
                                -
                                -    public static String parse(String epcHex) {
                                -        return epcHex == null ? null : epcHex.substring(0, 14);
                                -    }
                                -}
                                """),
                        new FileChange(
                                "src/test/java/com/example/inventory/epc/EpcDecoderTest.java",
                                "src/test/java/com/example/inventory/epc/EpcDecoderTest.java",
                                FileChangeType.ADDED, """
                                @@ -0,0 +1,23 @@
                                +package com.example.inventory.epc;
                                +
                                +import org.junit.jupiter.api.Test;
                                +
                                +import static org.assertj.core.api.Assertions.assertThat;
                                +import static org.assertj.core.api.Assertions.assertThatThrownBy;
                                +
                                +class EpcDecoderTest {
                                +
                                +    private final EpcDecoder decoder = new EpcDecoder();
                                +
                                +    @Test
                                +    void decodesValidSgtin96() {
                                +        EpcDecoder.DecodedEpc decoded = decoder.decode("3074257BF7194E4000001A85");
                                +        assertThat(decoded.serialNumber()).isEqualTo(6789L);
                                +    }
                                +
                                +    @Test
                                +    void rejectsNonHexInput() {
                                +        assertThatThrownBy(() -> decoder.decode("ZZZZ257BF7194E4000001A85"))
                                +                .isInstanceOf(IllegalArgumentException.class);
                                +    }
                                +}
                                """)));
    }

    private static MergeRequest ignoreEmptyTagReadsMergeRequest() {
        return new MergeRequest(
                9043, 43, PROJECT_ID,
                "DEMO-1002 Ignore tag reads without an EPC",
                "Readers occasionally report reads with an empty EPC. These are now skipped.",
                "bugfix/ignore-empty-tag-reads",
                "main",
                "demo-user-b",
                List.of(new FileChange(TAG_READ_SERVICE, TAG_READ_SERVICE, FileChangeType.MODIFIED, """
                        @@ -14,2 +14,5 @@ public class TagReadService {
                             public TagRead recordRead(String readerId, String epcHex) {
                        +        if (epcHex == null || epcHex.isBlank()) {
                        +            return null;
                        +        }
                                 String productCode = LegacyEpcParser.parse(epcHex);
                        """)));
    }

    private static MergeRequest tagReadLoggingMergeRequest() {
        return new MergeRequest(
                9044, 44, PROJECT_ID,
                "Improve tag read logging",
                "Implements DEMO-1003.\nAdds a debug log line for every recorded tag read.",
                "chore/tag-read-logging",
                "main",
                "demo-user-a",
                List.of(new FileChange(TAG_READ_SERVICE, TAG_READ_SERVICE, FileChangeType.MODIFIED, """
                        @@ -20,2 +20,3 @@ public class TagReadService {
                                 read.setProductCode(productCode);
                        +        log.debug("Recorded tag read for reader {}", readerId);
                                 return repository.save(read);
                        """)));
    }

    private static MergeRequest textUtilsRefactoringMergeRequest() {
        String path = "src/main/java/com/example/inventory/util/TextUtils.java";
        return new MergeRequest(
                9045, 45, PROJECT_ID,
                "Use StandardCharsets in TextUtils",
                "Small refactoring without a ticket: use StandardCharsets.UTF_8 instead of looking up UTF-8 by name.",
                "refactor/text-utils-charsets",
                "main",
                "demo-user-c",
                List.of(new FileChange(path, path, FileChangeType.MODIFIED, """
                        @@ -10,3 +10,3 @@ public final class TextUtils {
                             public static byte[] toBytes(String value) {
                        -        return value.getBytes(Charset.forName("UTF-8"));
                        +        return value.getBytes(StandardCharsets.UTF_8);
                             }
                        """)));
    }

    private static MergeRequest readerHealthMergeRequest() {
        String path = "src/main/java/com/example/inventory/reader/ReaderHealthController.java";
        return new MergeRequest(
                9046, 46, PROJECT_ID,
                "Add reader health endpoint",
                "Exposes the last heartbeat of each RFID reader.",
                "feature/DEMO-9999-reader-health",
                "main",
                "demo-user-b",
                List.of(new FileChange(path, path, FileChangeType.ADDED, """
                        @@ -0,0 +1,12 @@
                        +package com.example.inventory.reader;
                        +
                        +@RestController
                        +@RequestMapping("/readers")
                        +public class ReaderHealthController {
                        +
                        +    private final ReaderRegistry registry;
                        +
                        +    @GetMapping("/{readerId}/health")
                        +    public ReaderHealth health(@PathVariable String readerId) { return registry.health(readerId); }
                        +
                        +}
                        """)));
    }

    private static MergeRequest epcValidationMergeRequest() {
        return new MergeRequest(
                9047, 47, PROJECT_ID,
                "DEMO-1002: Validate EPC before decoding",
                "Follow-up for DEMO-1001. Also relevant to DEMO-1003.",
                "feature/DEMO-1001-epc-validation",
                "main",
                "demo-user-c",
                List.of(new FileChange(EPC_DECODER, EPC_DECODER, FileChangeType.MODIFIED, """
                        @@ -13,2 +13,5 @@ public class EpcDecoder {
                             public DecodedEpc decode(String epcHex) {
                        +        if (epcHex != null) {
                        +            epcHex = epcHex.trim();
                        +        }
                                 if (epcHex == null || epcHex.length() != EPC_HEX_LENGTH || !epcHex.matches("[0-9A-Fa-f]+")) {
                        """)));
    }

    /**
     * Phase 2 sample: changes {@code ProductService} of the synthetic catalog provided by
     * {@link com.prsentinel.client.source.MockCodeSourceProvider}. The diff matches that source (new line numbers).
     */
    private static MergeRequest productDiscountMergeRequest() {
        String path = "src/main/java/com/example/catalog/product/ProductService.java";
        return new MergeRequest(
                9048, 48, PROJECT_ID,
                "Limit product discounts to 50 percent",
                "Validates discount percentages and rounds discounted prices to two decimal places.",
                "feature/DEMO-1004-discount-limit",
                "main",
                "demo-user-b",
                List.of(new FileChange(path, path, FileChangeType.MODIFIED, """
                        @@ -1,11 +1,14 @@
                         package com.example.catalog.product;

                         import java.math.BigDecimal;
                        +import java.math.RoundingMode;
                         import java.util.List;

                         /** Business logic for products. */
                         public class ProductService {

                        +    private static final BigDecimal MAX_DISCOUNT_PERCENT = new BigDecimal("50");
                        +
                             private final ProductRepository productRepository;

                             public ProductService(ProductRepository productRepository) {
                        @@ -22,9 +25,13 @@ public class ProductService {
                             }

                             public Product applyDiscount(String sku, BigDecimal percent) {
                        +        if (percent.signum() < 0 || percent.compareTo(MAX_DISCOUNT_PERCENT) > 0) {
                        +            throw new IllegalArgumentException("Discount must be between 0 and 50 percent.");
                        +        }
                                 Product product = findProduct(sku);
                                 BigDecimal factor = BigDecimal.ONE.subtract(percent.movePointLeft(2));
                        -        Product discounted = new Product(product.sku(), product.name(), product.price().multiply(factor));
                        +        Product discounted = new Product(product.sku(), product.name(),
                        +                product.price().multiply(factor).setScale(2, RoundingMode.HALF_UP));
                                 productRepository.save(discounted);
                                 return discounted;
                             }
                        """)));
    }

    /** Phase 2 sample: no Java file changed, so the code analysis is skipped. */
    private static MergeRequest documentationOnlyMergeRequest() {
        return new MergeRequest(
                9049, 49, PROJECT_ID,
                "Document local setup",
                "Adds the local setup steps to the README.",
                "docs/local-setup",
                "main",
                "demo-user-c",
                List.of(new FileChange("README.md", "README.md", FileChangeType.MODIFIED, """
                        @@ -1,2 +1,4 @@
                         # Catalog
                         Synthetic product catalog.
                        +
                        +Run the tests with ./mvnw test.
                        """)));
    }

    /**
     * Phase 3 sample with deliberately built-in gaps against ticket DEMO-1005 (known ground truth for the AI review):
     * duplicates are checked case-sensitively although AC-2 requires case-insensitive rejection, the list is never
     * sorted although AC-3 requires alphabetical order, and no test is added. The diff matches the mock source.
     */
    private static MergeRequest categoryManagementMergeRequest() {
        String path = "src/main/java/com/example/catalog/category/CategoryService.java";
        return new MergeRequest(
                9050, 50, PROJECT_ID,
                "Allow adding product categories",
                "Adds CategoryService.addCategory and rejects duplicate categories.",
                "feature/DEMO-1005-category-management",
                "main",
                "demo-user-a",
                List.of(new FileChange(path, path, FileChangeType.MODIFIED, """
                        @@ -1,13 +1,21 @@
                         package com.example.catalog.category;

                        +import java.util.ArrayList;
                         import java.util.List;

                        -/** Product categories. Not related to products or discounts. */
                        +/** Product categories. */
                         public class CategoryService {

                        -    private final List<String> categories = List.of("Books", "Garden", "Toys");
                        +    private final List<String> categories = new ArrayList<>(List.of("Books", "Garden", "Toys"));

                             public List<String> listCategories() {
                        -        return categories;
                        +        return List.copyOf(categories);
                             }
                        +
                        +    public void addCategory(String name) {
                        +        if (categories.contains(name)) {
                        +            throw new IllegalArgumentException("Category already exists: " + name);
                        +        }
                        +        categories.add(name);
                        +    }
                         }
                        """)));
    }
}
