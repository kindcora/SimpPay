package org.simpmc.simppay.api;

public interface DatabaseSettings {

    public String getType();

    public String getHost();

    public int getPort();

    public String getDatabase();

    public String getUsername();

    public String getPassword();

    default String getMysqlParams() {
        return "useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
    }
}
