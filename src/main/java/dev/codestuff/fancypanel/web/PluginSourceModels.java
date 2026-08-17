package dev.codestuff.fancypanel.web;

import java.util.ArrayList;
import java.util.List;

public class PluginSourceModels {

    public static class SearchHit {
        public String source;
        public String projectId;
        public String slug;
        public String title;
        public String description;
        public String iconUrl;
        public String author;
        public long downloads;
        public List<String> loaders = new ArrayList<>();
    }

    public static class VersionInfo {
        public String source;
        public String versionId;
        public String versionNumber;
        public String name;
        public List<String> gameVersions = new ArrayList<>();
        public List<String> loaders = new ArrayList<>();
        public String fileUrl;
        public String fileName;
        public long fileSize;
        public String sha1;
        public String sha512;
        public String sha256;
    }
}
