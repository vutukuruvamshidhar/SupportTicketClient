package com.supportticket.client.model;

/**
 * A single assignee candidate sent to the browser during elicitation.
 */
public class ElicitationCandidate {

    private String id;
    private String name;
    private String email;

    public ElicitationCandidate() {}

    public ElicitationCandidate(String id, String name, String email) {
        this.id = id;
        this.name = name;
        this.email = email;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
}
