'use client';

import { useEffect, useRef, useState } from 'react';
import Link from 'next/link';
import { useRouter } from 'next/navigation';
import AuthShell from '@/components/AuthShell';
import { useAuth } from '@/context/AuthContext';

/**
 * Keycloak OIDC callback: Authorization Code + PKCE (S256).
 *
 * The verifier, state, issuer and client id were generated on the login page
 * and kept in sessionStorage (never in the URL). This page checks the state,
 * exchanges the code at the issuer token endpoint as a public client, stores
 * the access token and hydrates the local profile from /users/me. Nothing is
 * logged and the temporary PKCE state is cleared on every outcome.
 */
export default function OidcCallbackPage() {
  const router = useRouter();
  const { adoptToken } = useAuth();
  const [error, setError] = useState('');
  const started = useRef(false);

  useEffect(() => {
    if (started.current) return;
    started.current = true;

    const clearPkce = () => {
      ['oidc_state', 'oidc_verifier', 'oidc_issuer', 'oidc_client_id', 'oidc_redirect_uri'].forEach((k) =>
        sessionStorage.removeItem(k),
      );
    };

    (async () => {
      const params = new URLSearchParams(window.location.search);
      const oauthError = params.get('error');
      if (oauthError) {
        clearPkce();
        setError(params.get('error_description') || oauthError);
        return;
      }
      const code = params.get('code');
      const state = params.get('state');
      const savedState = sessionStorage.getItem('oidc_state');
      const verifier = sessionStorage.getItem('oidc_verifier');
      const issuer = sessionStorage.getItem('oidc_issuer');
      const clientId = sessionStorage.getItem('oidc_client_id');
      const redirectUri = sessionStorage.getItem('oidc_redirect_uri');

      if (
        !code ||
        !state ||
        !savedState ||
        state !== savedState ||
        !verifier ||
        !issuer ||
        !clientId ||
        !redirectUri
      ) {
        clearPkce();
        setError('Invalid or expired sign-in response. Please try again.');
        return;
      }

      try {
        const body = new URLSearchParams({
          grant_type: 'authorization_code',
          client_id: clientId,
          code,
          redirect_uri: redirectUri,
          code_verifier: verifier,
        });
        const res = await fetch(`${issuer}/protocol/openid-connect/token`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
          body: body.toString(),
        });
        const data = await res.json().catch(() => null);
        clearPkce();
        if (!res.ok || !data?.access_token) {
          setError(data?.error_description || data?.error || 'Token exchange failed.');
          return;
        }
        await adoptToken(data.access_token, {
          idToken: data.id_token,
          issuer,
          clientId,
        });
        router.replace('/dashboard');
      } catch (err) {
        clearPkce();
        setError(err.message || 'Could not complete the sign-in.');
      }
    })();
  }, [adoptToken, router]);

  return (
    <AuthShell title="Signing in…" subtitle="Completing Keycloak sign-in.">
      {error ? (
        <div
          role="alert"
          className="rounded-md border border-danger-500/25 bg-danger-500/10 px-3.5 py-3 text-sm text-danger-300"
        >
          {error}{' '}
          <Link href="/login" className="link">
            Back to sign in
          </Link>
        </div>
      ) : (
        <p className="text-sm text-content-muted">Exchanging the authorization code…</p>
      )}
    </AuthShell>
  );
}
