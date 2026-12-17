package com.tvkat4.tv.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

public class Channel implements Serializable {
    private int number;
    private String id;
    private String name;
    private String category;
    private String streamUrl;
    private List<String> backupUrls;
    private String logoUrl;
    private boolean isFavorite;
    private String userAgent;
    private String referrer;
    private String manifestType;
    private String licenseType;
    private String licenseKey;
    private String propsUrl;

    public Channel(int number, String id, String name, String category, String streamUrl) {
        this.number = number;
        this.id = id;
        this.name = name;
        this.category = category;
        this.streamUrl = streamUrl;
        this.backupUrls = new ArrayList<>();
        this.logoUrl = "";
        this.isFavorite = false;
        this.userAgent = "";
        this.referrer = "";
        this.manifestType = "";
        this.licenseType = "";
        this.licenseKey = "";
        this.propsUrl = streamUrl;
    }

    public Channel(int number, String id, String name, String category, String streamUrl, List<String> backupUrls) {
        this(number, id, name, category, streamUrl);
        if (backupUrls != null) {
            this.backupUrls.addAll(backupUrls);
        }
    }

    public int getNumber() {
        return number;
    }

    public void setNumber(int number) {
        this.number = number;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public String getStreamUrl() {
        return streamUrl;
    }

    public void setStreamUrl(String streamUrl) {
        this.streamUrl = streamUrl;
    }

    public List<String> getBackupUrls() {
        return backupUrls;
    }

    public void setBackupUrls(List<String> backupUrls) {
        this.backupUrls = backupUrls;
    }

    public void addBackupUrl(String url) {
        if (this.backupUrls == null) {
            this.backupUrls = new ArrayList<>();
        }
        this.backupUrls.add(url);
    }

    public String getLogoUrl() {
        return logoUrl;
    }

    public void setLogoUrl(String logoUrl) {
        this.logoUrl = logoUrl;
    }

    public boolean isFavorite() {
        return isFavorite;
    }

    public void setFavorite(boolean favorite) {
        isFavorite = favorite;
    }

    public String getUserAgent() {
        return userAgent;
    }

    public void setUserAgent(String userAgent) {
        this.userAgent = userAgent;
    }

    public String getReferrer() {
        return referrer;
    }

    public void setReferrer(String referrer) {
        this.referrer = referrer;
    }

    public String getManifestType() {
        return manifestType;
    }

    public void setManifestType(String manifestType) {
        this.manifestType = manifestType;
    }

    public String getLicenseType() {
        return licenseType;
    }

    public void setLicenseType(String licenseType) {
        this.licenseType = licenseType;
    }

    public String getLicenseKey() {
        return licenseKey;
    }

    public void setLicenseKey(String licenseKey) {
        this.licenseKey = licenseKey;
    }

    public String getPropsUrl() {
        return propsUrl;
    }

    public void setPropsUrl(String propsUrl) {
        this.propsUrl = propsUrl;
    }
}
