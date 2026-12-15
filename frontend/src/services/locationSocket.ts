import { Client } from '@stomp/stompjs';
import { getCsrf, httpClient } from '../api/httpClient';

export interface DriverLocation {
  driverId: number;
  latitude: number;
  longitude: number;
}

export function subscribeToLocations(onLocation: (location: DriverLocation) => void, onError: () => void) {
  let stopped = false;
  const url = new URL('/ws/websocket', window.location.href);
  url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:';
  const client = new Client({
    brokerURL: url.toString(),
    reconnectDelay: 0,
    connectionTimeout: 5000,
    onConnect: () => {
      client.subscribe('/user/queue/driver-location', (message) => {
        if (!stopped) onLocation(JSON.parse(message.body) as DriverLocation);
      });
    },
    onStompError: onError,
    onWebSocketClose: () => { if (!stopped) onError(); },
  });
  // Check that the HTTP session is usable before opening an authenticated connection.
  void httpClient.get('/me').then(getCsrf).then((csrf) => {
    if (stopped) return;
    client.connectHeaders = { [csrf.headerName]: csrf.token };
    client.activate();
  }).catch(() => { if (!stopped) onError(); });
  return () => {
    stopped = true;
    void client.deactivate();
  };
}
