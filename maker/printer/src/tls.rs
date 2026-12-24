//! Encrypted connections to a device that made its own certificate: the first one seen is remembered.
use crate::R;
use rustls::client::danger::{HandshakeSignatureValid, ServerCertVerified, ServerCertVerifier};
use rustls::crypto::{CryptoProvider, ring};
use rustls::pki_types::{CertificateDer, ServerName, UnixTime};
use rustls::{CertificateError, ClientConfig, ClientConnection, DigitallySignedStruct, Error, SignatureScheme, StreamOwned};
use std::net::{IpAddr, SocketAddr, TcpStream};
use std::sync::{Arc, Mutex};
use std::time::Duration;

pub type Stream = StreamOwned<ClientConnection, TcpStream>;

#[derive(Clone, Default, Debug)]
pub struct Seen { pub print: String, pub name: String }

#[derive(Debug)]
struct Pin { want: Mutex<Option<String>>, seen: Mutex<Seen>, provider: Arc<CryptoProvider> }

/// One step through DER: tag, content, and what follows.
fn der(b: &[u8]) -> Option<(u8, &[u8], &[u8])> {
    let (&tag, r) = b.split_first()?; let (&l, mut r) = r.split_first()?;
    let n = if l < 128 { l as usize } else { let k = (l & 127) as usize; if k == 0 || k > 4 || r.len() < k { return None; } let v = r[..k].iter().fold(0usize, |a, &c| a << 8 | c as usize); r = &r[k..]; v };
    (r.len() >= n).then(|| (tag, &r[..n], &r[n..]))
}
/// Name of the owner and the public key. Read by hand, because these certificates may be older in form than libraries accept.
fn owner(cert: &[u8]) -> Option<(String, &[u8])> {
    let (_, c, _) = der(cert)?; let (_, mut t, _) = der(c)?;
    if t.first() == Some(&0xa0) { t = der(t)?.2; }
    for _ in 0..4 { t = der(t)?.2; } // number, method, issuer, dates
    let (_, name, rest) = der(t)?; let (_, key, _) = der(rest)?; let (_, _, bits) = der(key)?; let (tag, bits, _) = der(bits)?;
    if tag != 3 || bits.first() != Some(&0) { return None; }
    let mut cn = String::new(); let mut n = name;
    while let Some((_, set, rest)) = der(n) { n = rest; if let Some((_, pair, _)) = der(set) && let Some((6, id, v)) = der(pair) && id == [0x55, 4, 3] && let Some((_, v, _)) = der(v) { cn = String::from_utf8_lossy(v).into_owned(); } }
    Some((cn, &bits[1..]))
}
fn hex(b: &[u8]) -> String { b.iter().map(|v| format!("{v:02x}")).collect() }

impl Pin {
    fn signed(&self, message: &[u8], cert: &CertificateDer<'_>, dss: &DigitallySignedStruct) -> Result<HandshakeSignatureValid, Error> {
        let bad = || Error::InvalidCertificate(CertificateError::BadSignature); let (_, key) = owner(cert).ok_or_else(bad)?;
        let algs = &self.provider.signature_verification_algorithms; let (_, list) = algs.mapping.iter().find(|m| m.0 == dss.scheme).ok_or_else(bad)?;
        list.iter().any(|a| a.verify_signature(key, message, dss.signature()).is_ok()).then(HandshakeSignatureValid::assertion).ok_or_else(bad)
    }
}
impl ServerCertVerifier for Pin {
    fn verify_server_cert(&self, cert: &CertificateDer<'_>, _: &[CertificateDer<'_>], _: &ServerName<'_>, _: &[u8], _: UnixTime) -> Result<ServerCertVerified, Error> {
        let bad = || Error::InvalidCertificate(CertificateError::BadEncoding); let (name, _) = owner(cert).ok_or_else(bad)?;
        let print = hex(self.provider.cipher_suites.iter().find_map(|s| s.tls13().filter(|s| s.common.hash_provider.output_len() == 32)).ok_or_else(bad)?.common.hash_provider.hash(cert).as_ref());
        let mut want = self.want.lock().unwrap(); if want.as_ref().is_some_and(|w| *w != print) { return Err(Error::InvalidCertificate(CertificateError::ApplicationVerificationFailure)); }
        *want = Some(print.clone()); *self.seen.lock().unwrap() = Seen { print, name }; Ok(ServerCertVerified::assertion())
    }
    fn verify_tls12_signature(&self, m: &[u8], c: &CertificateDer<'_>, d: &DigitallySignedStruct) -> Result<HandshakeSignatureValid, Error> { self.signed(m, c, d) }
    fn verify_tls13_signature(&self, m: &[u8], c: &CertificateDer<'_>, d: &DigitallySignedStruct) -> Result<HandshakeSignatureValid, Error> { self.signed(m, c, d) }
    fn supported_verify_schemes(&self) -> Vec<SignatureScheme> { self.provider.signature_verification_algorithms.supported_schemes() }
}

/// All connections to one printer. The certificate must be the same for each of them.
#[derive(Clone)]
pub struct Door { pub ip: IpAddr, config: Arc<ClientConfig>, pin: Arc<Pin> }
impl Door {
    pub fn new(ip: IpAddr, trust: &str) -> R<Self> {
        #[allow(deprecated)] // printers do not know newer key exchanges
        let provider = Arc::new(ring::default_provider());
        let pin = Arc::new(Pin { want: Mutex::new((!trust.is_empty()).then(|| trust.to_string())), seen: Default::default(), provider: provider.clone() });
        let config = ClientConfig::builder_with_provider(provider).with_safe_default_protocol_versions().map_err(|e| e.to_string())?.dangerous().with_custom_certificate_verifier(pin.clone()).with_no_client_auth();
        Ok(Self { ip, config: Arc::new(config), pin })
    }
    pub fn seen(&self) -> Seen { self.pin.seen.lock().unwrap().clone() }
    pub fn tcp(&self, port: u16) -> R<TcpStream> {
        let t = TcpStream::connect_timeout(&SocketAddr::new(self.ip, port), Duration::from_secs(6)).map_err(|_| "The printer does not answer. Is it switched on, in the same Wi-Fi, and is the address right?".to_string())?;
        let _ = t.set_nodelay(true); let _ = t.set_read_timeout(Some(Duration::from_secs(12))); let _ = t.set_write_timeout(Some(Duration::from_secs(20))); Ok(t)
    }
    /// Shakes hands at once, so that a wrong certificate shows before anything secret is sent.
    pub fn tls(&self, mut t: TcpStream) -> R<Stream> {
        let mut c = ClientConnection::new(self.config.clone(), ServerName::from(self.ip)).map_err(|e| e.to_string())?;
        while c.is_handshaking() { c.complete_io(&mut t).map_err(|e| if e.to_string().contains("ApplicationVerificationFailure") { "This is not the printer Maker knows under this address. If you changed the printer, tap “Use another printer” and connect again.".into() } else { format!("No safe connection to the printer: {e}") })?; }
        Ok(StreamOwned::new(c, t))
    }
    pub fn open(&self, port: u16) -> R<Stream> { self.tls(self.tcp(port)?) }
}
