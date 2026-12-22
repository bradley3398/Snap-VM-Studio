(function () {
  const tabButtons = document.querySelectorAll('.tab-btn');
  const tabPanels = document.querySelectorAll('[data-tab-panel]');

  tabButtons.forEach((btn) => {
    btn.addEventListener('click', () => {
      const target = btn.getAttribute('data-tab');
      tabButtons.forEach((b) => {
        b.classList.toggle('active', b === btn);
        b.setAttribute('aria-selected', String(b === btn));
      });
      tabPanels.forEach((panel) => {
        panel.classList.toggle('hidden', panel.getAttribute('data-tab-panel') !== target);
      });
    });
  });

  const ramSelect = document.getElementById('checker-ram');
  const gpuSelect = document.getElementById('checker-gpu');
  const abiSelect = document.getElementById('checker-abi');
  const outEl = document.getElementById('checker-output');

  function updateChecker() {
    if (!ramSelect || !gpuSelect || !abiSelect || !outEl) return;
    const ramMb = parseInt(ramSelect.value, 10);
    const gpu = gpuSelect.value;
    const abi = abiSelect.value;

    let tier = 'STANDARD';
    let tb = 256;
    let qemuCap = Math.floor((ramMb * 0.55) / 256) * 256;
    let desktop = 'XFCE4';
    if (ramMb < 5120) {
      tier = 'LITE';
      tb = 128;
      qemuCap = Math.min(1536, Math.floor((ramMb * 0.40) / 256) * 256);
      desktop = 'LXQt';
    } else if (ramMb >= 10752) {
      tier = 'ULTRA';
      tb = 512;
      qemuCap = Math.min(8192, Math.floor((ramMb * 0.60) / 256) * 256);
      desktop = 'XFCE4 + 21:9 3440×1440';
    }

    const gpuRouteMap = {
      adreno: 'Turnip Vulkan ICD + Zink (guarded /dev/kgsl-3d0 check; VirGL/llvmpipe fallback)',
      mali: 'Native System Vulkan / Verified VirGL (KGSL probe strictly disabled)',
      xclipse: 'Native System Vulkan / Verified VirGL (RDNA safe path; KGSL disabled)',
      powervr: 'Native System Vulkan / LLVMpipe software fallback (KGSL disabled)',
      intel: 'Native x86_64 System Vulkan / LLVMpipe'
    };

    const abiRouteMap = {
      'arm64-v8a': 'Full 64-bit pack: snapvm-runtime-arm64-v8a (QEMU 11.2.0 + Linux + ARM64EC Wine/Proton)',
      'x86_64': 'Full 64-bit pack: snapvm-runtime-x86_64 (Chromebook / x86_64 native QEMU 11.2.0)',
      'armeabi-v7a': '32-bit limited mode: lightweight diagnostics & remote VNC/RDP viewer (no 64-bit Wine/QEMU crash)'
    };

    outEl.innerHTML =
      '<strong>Recommended Tier: ' + tier + '</strong> &nbsp;•&nbsp; ' +
      'QEMU Cap: <code>' + qemuCap + ' MB</code> &nbsp;•&nbsp; ' +
      'TB Cache: <code>' + tb + ' MB</code> &nbsp;•&nbsp; ' +
      'Desktop: <code>' + desktop + '</code><br />' +
      '<strong>GPU Route:</strong> ' + (gpuRouteMap[gpu] || gpuRouteMap.mali) + '<br />' +
      '<strong>ABI Pack:</strong> ' + (abiRouteMap[abi] || abiRouteMap['arm64-v8a']);
  }

  [ramSelect, gpuSelect, abiSelect].forEach((el) => {
    if (el) el.addEventListener('change', updateChecker);
  });
  updateChecker();
})();
