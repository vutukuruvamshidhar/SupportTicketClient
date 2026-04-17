package com.supportticket.client.model;

/**
 * Sent by the browser to /app/elicitation-response after the user selects
 * an assignee from the disambiguation list.
 *
 * Fields match AssigneeSelection on the MCP server side.
 */
public class ElicitationResponse {

    private String selectedId;
    private String selectedName;

    public ElicitationResponse() {}

    public ElicitationResponse(String selectedId, String selectedName) {
        this.selectedId = selectedId;
        this.selectedName = selectedName;
    }

    public String getSelectedId() { return selectedId; }
    public void setSelectedId(String selectedId) { this.selectedId = selectedId; }

    public String getSelectedName() { return selectedName; }
    public void setSelectedName(String selectedName) { this.selectedName = selectedName; }
}
