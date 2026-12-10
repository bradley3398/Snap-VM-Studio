                if (assetId == VmAssetId.WINLATOR_GLIBC_SYSROOT_AMD64) {
                    val totalPkgs = WinlatorSysrootProvisioner.BIONIC_ARM64_SYSROOT_PACKAGES.size.toLong()
                    var completedPkgs = 0L
                    val provRes = WinlatorSysrootProvisioner.ensureBionicArm64SysrootProvisioned(context.filesDir) { status ->
                        if (status.startsWith("Downloading ") || status.startsWith("Extracting ")) {
                            completedPkgs = (completedPkgs + 1L).coerceAtMost(totalPkgs)
                        }
                        updateState(
                            assetId,
                            current.copy(
                                downloadUrl = assetId.defaultUrl,
                                downloadedBytes = completedPkgs,
                                totalBytes = totalPkgs,
                                phase = AssetDownloadPhase.DOWNLOADING,
                                errorMessage = status
                            )
                        )
                    }
                    if (provRes.isSuccess) {
                        val fileCount = provRes.getOrDefault(0)
                        runCatching {
                            targetFile.writeText("bionic-arm64-sysroot:files=$fileCount\n")
                        }
                        val sha = computeFileSha256(targetFile)
                        val verifiedState = current.copy(
                            localFilePath = targetFile.absolutePath,
                            downloadUrl = assetId.defaultUrl,
                            downloadedBytes = targetFile.length().coerceAtLeast(1L),
                            totalBytes = targetFile.length().coerceAtLeast(1L),
                            computedSha256 = sha,
                            phase = AssetDownloadPhase.VERIFIED_READY,
                            errorMessage = null
                        )
                        updateState(assetId, verifiedState)
                        onComplete?.invoke(verifiedState)
                    } else {
                        val failState = current.copy(
                            phase = AssetDownloadPhase.ERROR,
                            errorMessage = provRes.exceptionOrNull()?.message ?: "Failed to provision Bionic ARM64 Sysroot"
                        )
                        updateState(assetId, failState)
                        onComplete?.invoke(failState)
                    }
                    return@launch
                }