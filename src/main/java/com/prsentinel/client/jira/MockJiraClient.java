package com.prsentinel.client.jira;

import com.prsentinel.dto.jira.JiraTicket;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;

/**
 * In-memory {@link JiraClient} with fixed sample tickets. Makes no network calls.
 *
 * <pre>
 *  DEMO-1001  Story  numbered acceptance criteria (one spans two lines)
 *  DEMO-1002  Bug    bulleted acceptance criteria
 *  DEMO-1003  Task   no acceptance criteria section
 *  DEMO-1004  Story  numbered acceptance criteria (Phase 2 code analysis sample, merge request !48)
 *  DEMO-1005  Story  numbered acceptance criteria (Phase 3 AI review sample, merge request !50)
 *  any other key     not found
 * </pre>
 *
 * <p>Active when {@code pr-sentinel.jira.client=mock} (the default, also used when the property is missing).
 * A real implementation will be activated with a different value, so only one JiraClient bean ever exists.
 */
@Component
@ConditionalOnProperty(name = "pr-sentinel.jira.client", havingValue = "mock", matchIfMissing = true)
public class MockJiraClient implements JiraClient {

    private final Map<String, JiraTicket> ticketsByKey = Map.of(
            "DEMO-1001", new JiraTicket(
                    "DEMO-1001",
                    "Decode SGTIN-96 EPC values from RFID tag reads",
                    """
                    As an inventory analyst, I want EPC values from RFID tag reads to be decoded
                    so that each tag read can be matched to a product (GTIN) and serial number.

                    Acceptance Criteria:
                    1. Given a valid SGTIN-96 EPC hex string, the system decodes the company prefix,
                       item reference and serial number.
                    2. EPC values that are not 24 hexadecimal characters are rejected with a
                       descriptive validation error.
                    3. Every tag read persisted by TagReadService includes the decoded GTIN.
                    4. The legacy EPC parser is removed and no longer referenced.

                    Notes:
                    Decoding follows the GS1 EPC Tag Data Standard, partition value 5.
                    """,
                    "In Review",
                    "Story"),
            "DEMO-1002", new JiraTicket(
                    "DEMO-1002",
                    "Tag reads without an EPC cause errors",
                    """
                    Some readers send heartbeat reads with an empty EPC, which currently fail with an exception.

                    Acceptance Criteria:
                    - Tag reads without an EPC are ignored and not persisted.
                    - Every ignored read is logged at WARN level with the reader ID.
                    - The number of ignored reads is exposed as the metric tag_reads_ignored_total.
                    """,
                    "In Progress",
                    "Bug"),
            "DEMO-1003", new JiraTicket(
                    "DEMO-1003",
                    "Improve observability of tag reads",
                    """
                    Support needs better logging to investigate missing tag reads.
                    Details to be agreed with the support team.
                    """,
                    "To Do",
                    "Task"),
            "DEMO-1004", new JiraTicket(
                    "DEMO-1004",
                    "Limit product discounts",
                    """
                    As a catalog manager, I want discounts to be limited so that products are never sold below
                    half their price.

                    Acceptance Criteria:
                    1. Discounts above 50 percent are rejected with a validation error.
                    2. Negative discounts are rejected.
                    3. Discounted prices are rounded to two decimal places (half up).
                    """,
                    "In Review",
                    "Story"),
            "DEMO-1005", new JiraTicket(
                    "DEMO-1005",
                    "Manage product categories",
                    """
                    As a catalog manager, I want to add product categories so that new product lines can be organised.

                    Acceptance Criteria:
                    1. A new category can be added by name.
                    2. Duplicate category names are rejected, regardless of upper or lower case.
                    3. Categories are always listed in alphabetical order.
                    """,
                    "In Review",
                    "Story"));

    @Override
    public Optional<JiraTicket> findTicket(String key) {
        return Optional.ofNullable(ticketsByKey.get(key));
    }
}
