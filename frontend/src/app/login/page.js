'use client';

import { useEffect, useState } from 'react';
import Link from 'next/link';
import { useRouter } from 'next/navigation';
import { useAuth } from '@/context/AuthContext';
import { useToast } from '@/components/Toast';
import AuthShell from '@/components/AuthShell';
import { authOidcConfig } from '@/lib/api';

function base64Url(buffer) {
  let binary = '';
  new Uint8Array(buffer).forEach((b) => {
    binary += String.fromCharCode(b);
  });
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function randomUrlSafe(bytes = 64) {
  const arr = new Uint8Array(bytes);
  crypto.getRandomValues(arr);
  return base64Url(arr.buffer);
}

export default function LoginPage() {
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(false);
  const [oidc, setOidc] = useState(null);

  const { login, isAuthenticated, loading: authLoading } = useAuth();
  const { addToast } = useToast();
  const router = useRouter();

  useEffect(() => {
    if (!authLoading && isAuthenticated) {
      router.push('/dashboard');
    }
  }, [isAuthenticated, authLoading, router]);

  // Public OIDC config: when the backend runs in Keycloak mode, the local
  // password form is replaced by the Authorization Code + PKCE button.
  useEffect(() => {
    let cancelled = false;
    authOidcConfig()
      .then((cfg) => {
        if (!cancelled) setOidc(cfg);
      })
      .catch(() => {
        if (!cancelled) setOidc({ enabled: false });
      });
    return () => {
      cancelled = true;
    };
  }, []);

  const startKeycloakLogin = async () => {
    if (!oidc?.enabled || !oidc.issuer || !oidc.clientId) return;
    setError('');
    try {
      const verifier = randomUrlSafe(64);
      const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier));
      const challenge = base64Url(digest);
      const state = randomUrlSafe(24);
      const redirectUri = `${window.location.origin}/auth/callback`;
      sessionStorage.setItem('oidc_state', state);
      sessionStorage.setItem('oidc_verifier', verifier);
      sessionStorage.setItem('oidc_issuer', oidc.issuer);
      sessionStorage.setItem('oidc_client_id', oidc.clientId);
      sessionStorage.setItem('oidc_redirect_uri', redirectUri);
      const params = new URLSearchParams({
        client_id: oidc.clientId,
        response_type: 'code',
        scope: 'openid email profile',
        redirect_uri: redirectUri,
        state,
        code_challenge: challenge,
        code_challenge_method: 'S256',
      });
      window.location.href = `${oidc.issuer}/protocol/openid-connect/auth?${params.toString()}`;
    } catch {
      setError('Could not start Keycloak sign-in (Web Crypto unavailable in this browser).');
    }
  };

  const handleSubmit = async (e) => {
    e.preventDefault();
    setError('');

    if (!email.trim() || !password) {
      setError('Enter your email address and password.');
      return;
    }

    setLoading(true);
    try {
      await login(email.trim(), password);
      addToast('Welcome back!', 'success');
      router.push('/dashboard');
    } catch (err) {
      setError(err.message || 'Unable to sign in');
    } finally {
      setLoading(false);
    }
  };

  return (
    <AuthShell
      title="Sign in"
      subtitle="Access your SwiftDeliver workspace."
      footer={
        <>
          Don&apos;t have an account?{' '}
          <Link href="/register" className="link">
            Create one
          </Link>
        </>
      }
    >
      {error && (
        <div
          role="alert"
          className="mb-5 rounded-md border border-danger-500/25 bg-danger-500/10 px-3.5 py-3 text-sm text-danger-300"
        >
          {error}
        </div>
      )}

      {oidc?.enabled ? (
        <div className="space-y-4">
          <button type="button" onClick={startKeycloakLogin} className="btn-primary w-full">
            Sign in with Keycloak
          </button>
          <p className="text-center text-xs text-content-faint">
            You will be redirected to the identity provider and back. Your password never reaches this app.
          </p>
        </div>
      ) : (
        <form onSubmit={handleSubmit} className="space-y-5">
          <div>
            <label htmlFor="login-email" className="label">
              Email address
            </label>
            <input
              id="login-email"
              type="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="you@company.com"
              className="input"
              required
              autoComplete="email"
              autoFocus
            />
          </div>

          <div>
            <label htmlFor="login-password" className="label">
              Password
            </label>
            <input
              id="login-password"
              type="password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="••••••••"
              className="input"
              required
              autoComplete="current-password"
            />
          </div>

          <button type="submit" disabled={loading} className="btn-primary w-full">
            {loading ? 'Signing in…' : 'Sign in'}
          </button>
        </form>
      )}
    </AuthShell>
  );
}
