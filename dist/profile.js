"use strict";

const profileConfig = window.MilelineAuthConfig;
const profileEnabled = /^https:\/\/[a-z0-9-]+\.supabase\.co\/?$/i.test(profileConfig.url)
  && /^sb_publishable_[A-Za-z0-9_-]+$/.test(profileConfig.publishableKey);
const profileStorageKey = "mileline.profile." + profileConfig.url.replace(/\/$/, "");
let profileSession = profileEnabled ? readStorage(profileStorageKey, null) : null;
let profileEmail = "";
let profileBusy = false;
let resendAfter = 0;

async function authRequest(path, method, body, token) {
  const response = await fetch(profileConfig.url.replace(/\/$/, "") + "/auth/v1/" + path, {
    method,
    headers:{ apikey:profileConfig.publishableKey, "Content-Type":"application/json",
      ...(token ? { Authorization:"Bearer " + token } : {}) },
    body:body ? JSON.stringify(body) : undefined
  });
  if (!response.ok) {
    const error = new Error("Account service request failed");
    error.status = response.status;
    throw error;
  }
  return response.status === 204 ? null : response.json();
}
function storeProfile(session) {
  profileSession = session;
  try {
    if (session) localStorage.setItem(profileStorageKey, JSON.stringify(session));
    else localStorage.removeItem(profileStorageKey);
  } catch {
    // The current profile remains available if local session persistence fails.
  }
}
function profileView(view, message = "") {
  el("profile-disabled").hidden = view !== "disabled";
  el("email-form").hidden = view !== "email";
  el("code-form").hidden = view !== "code";
  el("name-form").hidden = view !== "name";
  el("profile-message").textContent = message;
}
function presentProfile(user, message = "") {
  el("signed-in-email").textContent = user.email ?? "";
  el("profile-name").value = user.user_metadata?.display_name ?? "";
  profileView("name", message);
}
async function getProfileToken() {
  const stored = readStorage(profileStorageKey, profileSession);
  if (!stored?.refresh_token) return null;
  if (stored.access_token && stored.expires_at * 1000 > Date.now() + 30000) {
    profileSession = stored;
    return stored.access_token;
  }
  try {
    const session = await authRequest("token?grant_type=refresh_token", "POST", { refresh_token:stored.refresh_token });
    storeProfile({ access_token:session.access_token, refresh_token:session.refresh_token,
      expires_at:session.expires_at ?? Math.floor(Date.now() / 1000) + session.expires_in });
    return session.access_token;
  } catch (error) {
    if ([400, 401, 403].includes(error.status)) {
      storeProfile(null);
      return null;
    }
    throw error;
  }
}
async function profileAction(action, failureMessage) {
  if (profileBusy || !profileEnabled) return;
  profileBusy = true;
  const controls = el("profile-dialog").querySelectorAll(".profile-form button, .profile-form input");
  controls.forEach(control => { control.disabled = true; });
  try {
    await action();
  } catch (error) {
    el("profile-message").textContent = error.status === 429 ? "Too many attempts. Wait before trying again." : failureMessage;
  } finally {
    controls.forEach(control => { control.disabled = false; });
    profileBusy = false;
  }
}
async function requestCode(email) {
  await authRequest("otp", "POST", { email, create_user:true });
  profileEmail = email;
  resendAfter = Date.now() + 60000;
  el("profile-code").value = "";
  el("code-destination").textContent = "Enter the code sent to " + email + ".";
  profileView("code");
}

el("profile-open").addEventListener("click", () => {
  el("profile-dialog").showModal();
  if (!profileEnabled) return profileView("disabled");
  if (!profileSession && profileEmail) return profileView("code");
  profileView("email");
  profileAction(async () => {
    const token = await getProfileToken();
    if (token) presentProfile(await authRequest("user", "GET", null, token));
  }, "Could not load your profile. Check your connection and try again.");
});
el("email-form").addEventListener("submit", event => {
  event.preventDefault();
  const email = el("profile-email").value.trim();
  profileAction(() => requestCode(email), "Could not send a sign-in code. Check the email address and try again.");
});
el("change-email").addEventListener("click", () => {
  profileEmail = "";
  el("profile-code").value = "";
  profileView("email");
});
el("resend-code").addEventListener("click", () => {
  if (Date.now() < resendAfter) {
    el("profile-message").textContent = "Wait one minute after your last request before resending.";
    return;
  }
  if (profileEmail) profileAction(() => requestCode(profileEmail), "Could not resend the code. Try again.");
});
el("code-form").addEventListener("submit", event => {
  event.preventDefault();
  if (!profileEmail) return;
  const token = el("profile-code").value.trim();
  profileAction(async () => {
    const session = await authRequest("verify", "POST", { email:profileEmail, token, type:"email" });
    storeProfile({ access_token:session.access_token, refresh_token:session.refresh_token,
      expires_at:session.expires_at ?? Math.floor(Date.now() / 1000) + session.expires_in });
    profileEmail = "";
    el("profile-code").value = "";
    presentProfile(session.user);
  }, "The code could not be verified. Check it or request a new one.");
});
el("name-form").addEventListener("submit", event => {
  event.preventDefault();
  const name = el("profile-name").value.trim();
  if (!name) {
    el("profile-message").textContent = "Enter a display name.";
    return;
  }
  profileAction(async () => {
    const token = await getProfileToken();
    if (!token) return profileView("email", "Sign in again to edit your profile.");
    const user = await authRequest("user", "PUT", { data:{ display_name:name } }, token);
    presentProfile(user, "Profile saved.");
  }, "Could not save your profile. Try again.");
});
el("sign-out").addEventListener("click", () => {
  profileAction(async () => {
    const token = await getProfileToken();
    if (token) await authRequest("logout?scope=local", "POST", null, token);
    storeProfile(null);
    el("profile-email").value = "";
    el("profile-name").value = "";
    el("signed-in-email").textContent = "";
    profileView("email", "Signed out.");
  }, "Could not sign out. Check your connection and try again.");
});
