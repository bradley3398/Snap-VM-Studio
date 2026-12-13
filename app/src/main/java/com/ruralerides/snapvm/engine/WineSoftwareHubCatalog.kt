package com.ruralerides.snapvm.engine

data class CuratedSoftwareItem(
    val id: String,
    val name: String,
    val category: String,
    val description: String,
    val downloadUrl: String,
    val fileName: String,
    val isMsi: Boolean = false,
    val iconName: String = "ic_desktop"
)

object WineSoftwareHubCatalog {
    val items: List<CuratedSoftwareItem> = listOf(
        CuratedSoftwareItem(
            id = "notepad_plus_plus",
            name = "Notepad++",
            category = "Productivity & Dev",
            description = "Fast source code editor and text replacement tool for Windows.",
            downloadUrl = "https://github.com/notepad-plus-plus/notepad-plus-plus/releases/download/v8.5.8/npp.8.5.8.Installer.exe",
            fileName = "npp_installer.exe",
            isMsi = false
        ),
        CuratedSoftwareItem(
            id = "seven_zip",
            name = "7-Zip File Manager",
            category = "Utilities",
            description = "High compression file archiver supporting ZIP, 7Z, RAR, and TAR.",
            downloadUrl = "https://www.7-zip.org/a/7z2301-x64.exe",
            fileName = "7z_installer.exe",
            isMsi = false
        ),
        CuratedSoftwareItem(
            id = "putty",
            name = "PuTTY SSH & Telnet Client",
            category = "Networking",
            description = "Lightweight SSH, Telnet, and Rlogin client for remote terminal sessions.",
            downloadUrl = "https://the.earth.li/~sgtatham/putty/latest/w64/putty-64bit-0.80-installer.msi",
            fileName = "putty_installer.msi",
            isMsi = true
        ),
        CuratedSoftwareItem(
            id = "irfanview",
            name = "IrfanView Image Viewer",
            category = "Graphics & Media",
            description = "Blazing fast compact image viewer, converter, and thumbnail browser.",
            downloadUrl = "https://www.fosshub.com/IrfanView.html", // or direct mirror link
            fileName = "iview_installer.exe",
            isMsi = false
        ),
        CuratedSoftwareItem(
            id = "python_runtime",
            name = "Python 3.11 Runtime for Windows",
            category = "Development",
            description = "Official Python interpreter and standard library runtime for Windows x64.",
            downloadUrl = "https://www.python.org/ftp/python/3.11.5/python-3.11.5-amd64.exe",
            fileName = "python_installer.exe",
            isMsi = false
        )
    )
}
