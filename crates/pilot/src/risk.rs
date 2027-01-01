//! The things Atla may not do alone. This runs in our code, so no text on a screen and no model can talk its way past it.
use crate::screen::*;

/// Screens that decide what apps may do. Only the person presses anything there.
const OURS_TO_LEAVE: &[&str] = &["permissioncontroller", "packageinstaller", "com.android.vpndialogs", "com.expstudio.atlarilic.reef", "com.expstudio.atlarilic.fathom", "com.android.certinstaller", "credentialmanager", "com.android.managedprovisioning", "com.topjohnwu.magisk", "me.weishu.kernelsu"];
pub fn hands_off(pkg: &str) -> bool { OURS_TO_LEAVE.iter().any(|p| pkg.contains(p)) }

/// Word beginnings that mean money, sending, deleting or agreeing, in the languages our users write in.
const STEMS: &[(&str, &[&str])] = &[
    ("spend money", &["buy", "pay", "purchase", "checkout", "subscribe", "donate", "place order", "order now", "transfer", "kúpiť", "kup ", "kúpi", "koupit", "zaplatiť", "zaplatit", "platba", "objednať", "objednat", "prispieť", "kaufen", "bezahlen", "zahlen", "bestell", "abonnieren", "überweis", "comprar", "pagar", "pedir ahora", "suscrib", "acheter", "payer", "commander", "abonner", "acquista", "compra", "paga", "ordina", "kupuj", "kup teraz", "zapłać", "zamów", "vásárl", "fizet", "megrendel", "купить", "оплатить", "заказать", "купити", "cumpăr", "plăt", "kopen", "betalen", "satın al", "öde"]),
    ("send or post it", &["send", "post", "publish", "tweet", "submit", "odoslať", "odoslat", "odeslat", "poslať", "poslat", "zverejniť", "zveřejnit", "senden", "absenden", "veröffentlichen", "enviar", "publicar", "envoyer", "publier", "invia", "pubblica", "wyślij", "opublikuj", "küld", "közzétesz", "отправить", "опубликовать", "надіслати", "trimite", "verzend", "gönder"]),
    ("delete something", &["delete", "remove", "erase", "clear all", "clear data", "reset", "wipe", "discard", "empty trash", "uninstall", "format", "vymazať", "vymazat", "zmazať", "smazat", "odstrániť", "odstranit", "odinštal", "odinstal", "löschen", "entfernen", "zurücksetzen", "deinstall", "eliminar", "borrar", "desinstal", "supprimer", "effacer", "désinstall", "elimina", "cancella", "disinstall", "usuń", "odinstaluj", "törl", "eltávol", "удалить", "видалити", "șterge", "verwijder", "sil"]),
    ("install something", &["install", "inštalovať", "instalovat", "nainštalovať", "nainstalovat", "installieren", "instalar", "installer", "installa", "zainstaluj", "telepít", "установить", "встановити", "installeren", "yükle"]),
    ("sign in, agree or call", &["sign in", "log in", "login", "sign up", "create account", "agree", "accept", "allow", "i consent", "authorize", "call", "confirm", "prihlásiť", "přihlásit", "registrovať", "súhlas", "souhlas", "povoliť", "povolit", "potvrdiť", "potvrdit", "zavolať", "zavolat", "anmelden", "registrieren", "zustimmen", "akzeptieren", "erlauben", "bestätigen", "anrufen", "iniciar sesión", "aceptar", "permitir", "confirmar", "llamar", "connexion", "accepter", "autoriser", "confirmer", "appeler", "accedi", "accetta", "consenti", "conferma", "chiama", "zaloguj", "zgadzam", "akceptuj", "zezwól", "potwierdź", "zadzwoń", "bejelentkez", "elfogad", "engedélyez", "hívás", "войти", "принять", "разрешить", "подтвердить", "позвонить", "увійти", "прийняти", "дозволити"]),
];
/// Names that only look like one of the above.
const HARMLESS: &[&str] = &["sent", "payments history", "posts", "installed", "subscriptions", "calls", "shared with me", "comments", "buy again", "sender", "reset filter", "call history", "format text", "login history"];

/// Why pressing this needs a yes from the person, or nothing when it does not.
pub fn of_press(t: &Thing) -> Option<&'static str> {
    if t.is(EDIT) { return None; }
    of_name(&t.text).or_else(|| if t.text.is_empty() { of_name(&t.id.replace('_', " ")) } else { None })
}
pub fn of_name(name: &str) -> Option<&'static str> {
    let low = name.to_lowercase();
    if HARMLESS.contains(&low.trim()) { return None; }
    // Long texts are content, such as a video title or a mail. Their buttons have short names.
    let long = low.chars().count() > 48;
    let words: Vec<&str> = low.split(|c: char| !c.is_alphanumeric()).filter(|w| !w.is_empty()).collect();
    if long && words.len() > 9 { return None; }
    let flat = format!(" {} ", words.join(" "));
    STEMS.iter().find(|(_, l)| l.iter().any(|s| {
        let s = s.trim_end();
        // Short beginnings must be whole words, long ones may carry an ending.
        if s.chars().count() <= 5 { flat.contains(&format!(" {s} ")) } else { flat.contains(&format!(" {s}")) }
    })).map(|(why, _)| *why)
}
/// Enter in a search box searches. Anywhere else it may send.
pub fn of_enter(t: Option<&Thing>, pkg: &str) -> Option<&'static str> {
    const LOOKS: &[&str] = &["search", "find", "url", "address", "query", "hľada", "hleda", "suche", "suchen", "busca", "recherch", "cerca", "szuka", "keresés", "поиск", "пошук", "zoeken", "ara"];
    if ["browser", "aluminium", "chrome", "firefox", "launcher", "atlarilic.shore"].iter().any(|p| pkg.contains(p)) && t.is_none_or(|t| !t.is(EDIT) || t.id.contains("url") || t.id.contains("search")) { return None; }
    match t { Some(t) if format!("{} {}", t.id, t.text).to_lowercase().split(|c: char| !c.is_alphanumeric()).any(|w| LOOKS.iter().any(|l| if l.len() < 5 { w == *l } else { w.starts_with(l) })) => None, _ => Some("send it") }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn asks_before_what_cannot_be_undone() {
        for s in ["Buy now", "Pay €12.99", "Send", "Odoslať", "Delete", "Jetzt kaufen", "Install", "Uninstall", "Отправить", "Place order", "SUBSCRIBE", "Allow", "Call", "Zmazať všetko", "Supprimer"] { assert!(of_name(s).is_some(), "{s}"); }
    }
    #[test]
    fn leaves_ordinary_buttons_alone() {
        for s in ["Search", "Home", "Shorts", "Like this video", "Settings", "Back", "Sent", "Library", "Play", "Next", "Payload viewer", "Postcards", "How I built a tiny house and what it cost me to buy the land and pay everyone"] { assert!(of_name(s).is_none(), "{s}"); }
    }
    #[test]
    fn enter_in_a_chat_asks() {
        let chat = Thing { text: "Message".into(), id: "compose".into(), f: EDIT, ..Default::default() };
        let find = Thing { text: "Search YouTube".into(), id: "search_edit_text".into(), f: EDIT, ..Default::default() };
        assert!(of_enter(Some(&chat), "com.whatsapp").is_some() && of_enter(Some(&find), "com.google.android.youtube").is_none() && of_enter(None, "com.whatsapp").is_some());
    }
}
