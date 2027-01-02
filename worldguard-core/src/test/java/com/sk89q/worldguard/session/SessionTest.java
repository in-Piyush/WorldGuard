/*
 * WorldGuard, a suite of tools for Minecraft
 * Copyright (C) sk89q <http://www.sk89q.com>
 * Copyright (C) WorldGuard team and contributors
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Lesser General Public License as published by the
 * Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General Public License
 * for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */

package com.sk89q.worldguard.session;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sk89q.worldguard.LocalPlayer;
import com.sk89q.worldguard.TestPlayer;
import com.sk89q.worldguard.protection.flags.StateFlag.State;
import com.sk89q.worldguard.session.handler.Handler;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

public class SessionTest {

    private static class Invincible extends Handler {
        private final State state;

        private Invincible(Session session, State state) {
            super(session);
            this.state = state;
        }

        @Override
        public State getInvincibility(LocalPlayer player) {
            return state;
        }
    }

    private static class AlsoInvincible extends Invincible {
        private AlsoInvincible(Session session, State state) {
            super(session, state);
        }
    }

    private static Session createSession() {
        return new Session(new TestSessionManager());
    }

    private static class TestSessionManager extends AbstractSessionManager {
        @Override
        public void resetAllStates() {
        }
    }

    @Test
    public void testHandlersAreUsedInOrderAndReplaced() {
        Session session = createSession();
        LocalPlayer player = new TestPlayer("player");
        assertFalse(session.isInvincible(player));

        Invincible first = new Invincible(session, State.ALLOW);
        session.register(first);
        assertSame(first, session.getHandler(Invincible.class));
        assertTrue(session.isInvincible(player));

        session.register(new AlsoInvincible(session, State.DENY));
        assertFalse(session.isInvincible(player));

        // A handler of the same type takes the place of the previous one
        session.register(new AlsoInvincible(session, null));
        assertTrue(session.isInvincible(player));
        assertNull(session.getHandler(Handler.class));
    }

    @Test
    public void testExpiry() throws Exception {
        Session session = createSession();
        assertTrue(session.access(TimeUnit.MINUTES.toNanos(1)));
        assertFalse(session.isExpired(TimeUnit.MINUTES.toNanos(1)));
        Thread.sleep(5);
        assertTrue(session.isExpired(TimeUnit.MILLISECONDS.toNanos(1)));
        assertFalse(session.access(TimeUnit.MILLISECONDS.toNanos(1)));
    }
}
