"use strict";

let cardFile = null;
let cardRevision = 0;

function showAchievement(entry) {
  const dialog = el("card-dialog");
  const canvas = el("achievement");
  const image = canvas.getContext("2d");
  const revision = ++cardRevision;
  const distance = (entry.meters / unitLength()).toFixed(2);
  const duration = clock(entry.elapsed);
  const speed = entry.elapsed > 0 ? entry.meters * 1000 / entry.elapsed : null;
  const pace = paceString(speed, unitLength());
  const date = new Intl.DateTimeFormat(undefined, { dateStyle:"medium" }).format(entry.start);
  const filename = "mileline-run-" + new Date(entry.start).toISOString().slice(0, 10) + ".png";
  const save = el("save-card");
  const share = el("share-card");
  cardFile = null;
  save.disabled = true;
  share.disabled = true;
  share.hidden = false;
  el("card-message").textContent = "";
  canvas.setAttribute("aria-label", distance + " " + unit + ", elapsed time " + duration + ", average pace " + pace + ", " + date);

  image.fillStyle = "#191411";
  image.fillRect(0, 0, 1080, 1080);
  const glow = image.createLinearGradient(400, 850, 1080, 0);
  glow.addColorStop(0, "#191411");
  glow.addColorStop(1, "#50220f");
  image.fillStyle = glow;
  image.fillRect(0, 0, 1080, 1080);
  image.strokeStyle = "#fe6f3546";
  image.lineWidth = 3;
  for (let lane = 0; lane < 6; lane++) {
    image.beginPath();
    image.ellipse(1060, 108, 530 - lane * 40, 254 - lane * 19, -0.52, 0, 2 * Math.PI);
    image.stroke();
  }
  image.strokeStyle = "#85523b";
  image.strokeRect(40, 40, 1000, 1000);

  const text = (value, x, y, font, fill = "#fff3ec") => {
    image.font = font;
    image.fillStyle = fill;
    image.fillText(value, x, y);
  };
  image.fillStyle = brand;
  image.fillRect(86, 82, 54, 54);
  image.fillStyle = "#241109";
  for (let bar = 0; bar < 3; bar++) {
    const x = 97 + 10 * bar;
    const top = 112 - 6 * bar;
    image.beginPath();
    image.moveTo(x, 126);
    image.lineTo(x + 6, 126);
    image.lineTo(x + 15, top);
    image.lineTo(x + 9, top);
    image.closePath();
    image.fill();
  }
  text("MILELINE", 158, 124, "bold 37px sans-serif");
  text("RUN COMPLETE", 86, 360, "bold 30px monospace", "#ff9c76");
  text(distance, 76, 566, "bold 183px sans-serif");
  const unitX = Math.min(840, 105 + image.measureText(distance).width);
  text(unit.toUpperCase(), unitX, 551, "bold 58px sans-serif", "#ff9c76");
  text("DISTANCE", 89, 625, "bold 28px monospace", "#ddd0c8");

  image.fillStyle = brand;
  image.fillRect(86, 714, 908, 5);
  text("ELAPSED TIME", 86, 799, "bold 25px monospace", "#ddd0c8");
  text("AVG PACE", 570, 799, "bold 25px monospace", "#ddd0c8");
  text(duration, 86, 876, "bold 65px monospace");
  text(pace === "—" ? pace : pace + " /" + unit, 570, 876, "bold 62px monospace");
  text(date, 86, 983, "32px sans-serif", "#ddd0c8");

  dialog.showModal();
  canvas.toBlob(blob => {
    if (revision !== cardRevision || !dialog.open) return;
    if (!blob) {
      el("card-message").textContent = "Could not generate the image. Close the preview and try again.";
      return;
    }
    cardFile = new File([blob], filename, { type:"image/png" });
    save.disabled = false;
    share.hidden = !android && !navigator.canShare?.({ files:[cardFile] });
    share.disabled = share.hidden;
  }, "image/png");
}
function sendAndroidCard(file, shouldShare) {
  const reader = new FileReader();
  reader.addEventListener("load", () => android.sendCard(file.name, reader.result.split(",")[1], shouldShare));
  reader.addEventListener("error", () => { el("card-message").textContent = "Could not open the image. Try again."; });
  reader.readAsDataURL(file);
}
el("share-last").addEventListener("click", () => { if (history[0]) showAchievement(history[0]); });
el("card-dialog").addEventListener("close", () => { cardFile = null; });
el("save-card").addEventListener("click", () => {
  if (!cardFile) return;
  if (android) {
    sendAndroidCard(cardFile, false);
    return;
  }
  const url = URL.createObjectURL(cardFile);
  const link = document.createElement("a");
  link.href = url;
  link.download = cardFile.name;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 30000);
});
el("share-card").addEventListener("click", async () => {
  if (!cardFile) return;
  if (android) {
    sendAndroidCard(cardFile, true);
    return;
  }
  try {
    await navigator.share({ files:[cardFile], title:"Mileline run" });
  } catch (error) {
    if (error.name !== "AbortError") el("card-message").textContent = "Sharing is unavailable. Save the image to share it manually.";
  }
});
