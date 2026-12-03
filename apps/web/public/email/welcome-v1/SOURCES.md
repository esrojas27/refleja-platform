# Welcome artwork provenance

- `ufinet.png`: official UFINET wordmark, downloaded from
  https://www.ufinet.com/wp-content/uploads/2023/07/cropped-Logo.png.
  Retained only for previously delivered emails; new emails use the organization's uploaded logo or Refleja alone.
- `refleja.png`: unchanged copy of the repository brand asset
  `public/brand/RP_LOGO_PNG.png`.
- `laptop.png`: image generation from the welcome reference supplied and approved
  by the product owner on 2026-12-02. Isolated transparent laptop and plants;
  no real email addresses, passwords or recipient information.
- Other PNGs: native vector artwork authored in
  `scripts/build-welcome-email-art.mjs`, rendered with the existing Sharp package.

Laptop generation prompt:

> Extract ONLY the photorealistic silver laptop in the lower-right of the supplied
> welcome-email reference, with the small softly blurred green plants to its
> right. Tight landscape cutout on a transparent background with subtle natural
> contact shadow. Preserve laptop angle, silver chassis, keyboard, and screen
> showing the original Refleja Tu Interior monogram and Personal Branding artwork.
> Exclude all surrounding welcome text, account addresses, passwords, buttons,
> footer text and other icons. Include the whole laptop without cropping its
> chassis; match the clean cyan-white/navy styling.

Regenerate native icons/background using `node scripts/build-welcome-email-art.mjs`
after installing the web dependencies. The script preserves downloaded/generated
brand and laptop images. Keep this versioned directory available for old emails.
