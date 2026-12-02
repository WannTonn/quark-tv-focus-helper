#!/usr/bin/env python3
"""Configure a dedicated on-device ADB identity once; requires Python cryptography."""
import argparse
import base64
import datetime
import os
from pathlib import Path
import shlex
import shutil
import subprocess
import tempfile


def main():
    from cryptography import x509
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.x509.oid import NameOID

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--adb', default='adb')
    parser.add_argument('--serial', required=True)
    parser.add_argument('--pair-address', required=True, help='Current IP:pairing-port')
    parser.add_argument('--pair-code', help='One-time pairing code; prompted if omitted')
    args = parser.parse_args()
    if not args.pair_code:
        import getpass
        args.pair_code = getpass.getpass('TV pairing code: ')

    def run(arguments, env=None):
        result = subprocess.run([args.adb, *arguments], env=env, capture_output=True,
                                text=True, encoding='utf-8', errors='replace', timeout=30)
        if result.returncode:
            raise RuntimeError('Recovery provisioning ADB operation failed.')
        return result.stdout

    def shell(*arguments):
        return run(['-s', args.serial, 'shell', shlex.join(arguments)])

    with tempfile.TemporaryDirectory(prefix='qfh-identity-') as temporary:
        folder = Path(temporary) / '.android'
        folder.mkdir()
        env = dict(os.environ, ANDROID_USER_HOME=str(folder), ANDROID_SDK_HOME=temporary,
                   ADB_MDNS_AUTO_CONNECT='0')
        key_path = folder / 'adbkey'
        run(['keygen', str(key_path)], env)
        private_key = serialization.load_pem_private_key(key_path.read_bytes(), password=None)
        name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, 'Quark local recovery')])
        now = datetime.datetime.now(datetime.timezone.utc)
        certificate = (x509.CertificateBuilder().subject_name(name).issuer_name(name)
                       .public_key(private_key.public_key()).serial_number(x509.random_serial_number())
                       .not_valid_before(now - datetime.timedelta(days=1))
                       .not_valid_after(now + datetime.timedelta(days=3650))
                       .sign(private_key, hashes.SHA256()))
        encoded_key = base64.b64encode(private_key.private_bytes(
            serialization.Encoding.DER, serialization.PrivateFormat.PKCS8,
            serialization.NoEncryption())).decode('ascii')
        encoded_cert = base64.b64encode(certificate.public_bytes(serialization.Encoding.DER)).decode('ascii')
        # Windows ADB ignores SDK home variables and reads the profile's adbkey.
        # Keep the running primary server connected with its in-memory identity,
        # temporarily substitute only the key read by the separate pairing server,
        # and restore the original bytes even if pairing fails.
        host_key = Path.home() / '.android/adbkey'
        backup = folder / 'computer-key-backup'
        had_key = host_key.exists()
        if had_key:
            shutil.copyfile(host_key, backup)
        try:
            shutil.copyfile(key_path, host_key)
            run(['-P', '5038', 'start-server'], env)
            paired = run(['-P', '5038', 'pair', args.pair_address, args.pair_code], env)
            if 'Successfully paired' not in paired:
                raise RuntimeError('Pairing failed; use a fresh pairing code and pairing port.')
            public_key = key_path.with_suffix('.pub').read_text().split()[0]
            if public_key not in shell('dumpsys', 'adb'):
                raise RuntimeError('ADB server used a different identity; no app credentials were changed.')
            shell('pm', 'grant', 'local.quark.focushelper', 'android.permission.WRITE_SECURE_SETTINGS')
            response = shell('am', 'broadcast', '--include-stopped-packages', '--receiver-foreground',
                             '-n', 'local.quark.focushelper/.ConfigReceiver',
                             '--es', 'adb_key', encoded_key, '--es', 'adb_cert', encoded_cert)
            if 'Broadcast completed' not in response:
                raise RuntimeError('Identity provisioning did not finish.')
        finally:
            try:
                run(['-P', '5038', 'kill-server'], env)
            finally:
                if had_key:
                    shutil.copyfile(backup, host_key)
                else:
                    host_key.unlink(missing_ok=True)
    print('Recovery identity paired and saved privately on the device. No PC key was copied.')


if __name__ == '__main__':
    main()
