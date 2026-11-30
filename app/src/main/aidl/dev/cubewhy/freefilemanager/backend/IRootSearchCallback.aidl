package dev.cubewhy.freefilemanager.backend;

interface IRootSearchCallback {
    void onHit(
        String path,
        String name,
        boolean isDirectory,
        long size,
        long lastModified,
        String permissions,
        String octalMode,
        String owner,
        String symlinkTarget,
        boolean isBrokenSymlink,
        String relativePath,
        int matchLineNumber,
        String matchPreview
    );
    void onProgress(int scannedCount);
    void onComplete(int scannedCount, String errorMessage);
}