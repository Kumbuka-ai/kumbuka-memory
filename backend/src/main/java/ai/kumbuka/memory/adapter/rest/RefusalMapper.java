/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.memory.adapter.rest;

import ai.kumbuka.memory.adapter.payload.AssistantRefusals;
import ai.kumbuka.memory.adapter.payload.Payloads;
import ai.kumbuka.memory.domain.EntryView;
import ai.kumbuka.memory.domain.MemoryException;
import ai.kumbuka.memory.surface.AddressParser;
import ai.kumbuka.memory.surface.AssistantVerb;
import ai.kumbuka.memory.surface.CallerActor;
import ai.kumbuka.memory.surface.PermissionRefusal;
import ai.kumbuka.memory.surface.PlatformLog;
import ai.kumbuka.memory.surface.RefusalCatalogue;
import ai.kumbuka.memory.surface.RefusalCode;
import ai.kumbuka.memory.surface.SurfaceException;
import ai.kumbuka.memory.surface.UnexpectedFailures;
import ai.kumbuka.memory.surface.VerbSurface;
import ai.kumbuka.security.quarkus.CurrentCallFacts;
import io.quarkus.security.ForbiddenException;
import jakarta.inject.Inject;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;

/**
 * Every refusal of the REST surface, in its envelope and with its status: the
 * outermost edge, and with {@code McpAdapter} the only place a refusal is
 * caught (C8.2).
 *
 * <p>One mapper per type, nested here: the refusals of grammar and transport,
 * the refusals of a call's arguments among them, the domain's, and everything
 * else, which is ours and answered as {@code UNEXPECTED_FAILURE} with a
 * reference (C8.3).
 * Each refusal is answered on the surface the request names (C14.4): in the
 * generic vocabulary, or with {@code Kumbuka-Surface: assistant} as the
 * service's own MCP adapter answers it. The status is the same on both.
 *
 * <h2>The status is not a judgement made here</h2>
 *
 * Every refusal reaches the caller under a code of {@link RefusalCode}, and
 * the status is the code's (C8.5): one switch per refusal type, no default
 * branch that swallows a new reason. A {@code switch} over an enum with no
 * default is what makes an added reason a compile error rather than a silent
 * 500, and a silent 500 would be indefensible here: the codes are the
 * published contract of the surface.
 *
 * <h2>The two statuses that look wrong and are not</h2>
 *
 * {@code SCOPE_UNRESOLVED} answers <strong>404</strong> rather than 403. The
 * directory answers for the bound subject only and existence in its answer IS
 * the permission, so a 403 would confirm that a scope exists to a caller who
 * may not see it — turning the error path into a scope enumerator.
 *
 * <p>{@code SCOPE_LOCKED} answers <strong>409</strong> and {@code
 * SCOPE_READ_ONLY} <strong>403</strong>, and the split is the same one the
 * sibling services make. A lock is the scope's own state: the same caller with
 * the same token gets through once it is lifted, which is what 409 means. A
 * missing permission is about this caller and no state change lifts it, which
 * is what 403 means. A caller told the wrong one of those goes to the wrong
 * person.
 */
@Provider
public class RefusalMapper implements ExceptionMapper<SurfaceException> {

    /*
     * Every refusal at DEBUG, by its code (C13.3), through PlatformLog.
     *
     * DEBUG and not WARN, deliberately. A malformed address arrives on every
     * client typo, and a refusal log at WARN would make this service's
     * operational log writable by whoever calls it — flood the surface with
     * broken addresses and you fill the log. What belongs at WARN is a
     * statement about the deployment: a session the read contract could not
     * be bound for, written here where its refusal arrives. The one refusal
     * at ERROR is UNEXPECTED_FAILURE, written by UnexpectedFailures.
     *
     * The actor is absent, as everywhere in this service. A second
     * aggregatable record of who was refused what is how not-collecting
     * behavioural data gets circumvented without anybody deciding to.
     */

    @Inject RestCall call;
    @Inject VerbSurface verbs;
    @Inject CallerActor caller;

    @Override
    public Response toResponse(SurfaceException e) {
        PlatformLog.refused(PlatformLog.RefusalCode.of(e.reason()));
        int status = RefusalCode.of(e.reason()).status();
        if (e.concernsArguments()) {
            // A refusal of a call's arguments: one the call does not declare,
            // one it needs and did not get, one not of the declared kind.
            AssistantVerb verb = verbOf(call);
            return answer(status, call.assistant()
                ? AssistantRefusals.of(verb, e, seen(call, verbs, caller, Optional.empty()))
                : Payloads.RefusalPayload.argumentsOf(verb, e, call.named(verb)), null);
        }
        // The surface header is refused before the route is matched, and so
        // names no call; every other transport refusal names the call where
        // the route had resolved one.
        Optional<String> attempted = e.reason() == SurfaceException.Reason.HEADER_INVALID
            ? Optional.empty() : call.verb().map(call::named);
        return answer(status, Payloads.RefusalPayload.of(e, attempted,
            e.carried().stream().map(call::named).toList()), e.allow().orElse(null));
    }

    /** One refusal as an HTTP response: its status, its envelope, and for a 405 the methods. */
    static Response answer(int status, Payloads.RefusalPayload refusal, @Nullable String allow) {
        Response.ResponseBuilder response = Response.status(status)
            .type(MediaType.APPLICATION_JSON)
            .entity(refusal);
        // A 405 without Allow refuses without saying what would have worked,
        // which is the one thing the status is required to carry.
        if (allow != null) {
            response.header(HttpHeaders.ALLOW, allow);
        }
        return response.build();
    }

    /**
     * The verb the refused request called. Every resource method states it
     * before anything it calls can refuse, so its absence is a defect of the
     * resource and not a condition of the caller's.
     */
    static AssistantVerb verbOf(RestCall call) {
        return call.verb().orElseThrow(() -> new IllegalStateException(
            "a refusal arrived before the resource method stated its verb"));
    }

    /**
     * The entry a refusal concerns, as this caller would read it — or empty
     * where there is none it may see — for the assistant surface's
     * {@code state} and {@code next}.
     *
     * <p>Read in a transaction of its own, after the refused call's has been
     * rolled back, and through the ordinary read: whether the caller may see
     * the entry is the read contract's answer, asked again. Called only on the
     * assistant surface: the generic one carries neither member.
     */
    static Optional<EntryView> seen(RestCall call, VerbSurface verbs, CallerActor caller,
                                    Optional<MemoryException> refusal) {
        if (refusal.isPresent()) {
            Optional<EntryView> carried = AssistantRefusals.carried(refusal.get());
            if (carried.isPresent() || AssistantRefusals.concernsNoEntry(refusal.get())) {
                return carried;
            }
        }
        Optional<String> target = call.target();
        if (target.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(verbs.read(caller.current(), AddressParser.complete(target.get()))
                .entry());
        } catch (MemoryException | SurfaceException unreadable) {
            // The read's own refusal: the caller may not see the entry, or
            // there is none.
            return Optional.empty();
        } catch (ForbiddenException | NotFoundException unreadable) {
            // The permission check refused the read: the caller does not hold
            // the read permission, or the scope is not one it may address.
            return Optional.empty();
        } catch (RuntimeException failure) {
            // Not an answer about visibility but a failure nobody foresaw. It
            // is logged as one; the caller still gets the refusal of the call,
            // without the state of an entry nobody could read.
            UnexpectedFailures.logged(call.verb().map(AssistantVerb::verbName).orElse(null),
                failure);
            return Optional.empty();
        }
    }

    /** The domain's refusals, on the same envelope and the same discipline. */
    @Provider
    public static class Domain implements ExceptionMapper<MemoryException> {

        @Inject RestCall call;
        @Inject VerbSurface verbs;
        @Inject CallerActor caller;

        @Override
        public Response toResponse(MemoryException e) {
            return refusal(e, call, verbs, caller);
        }

        /** A refusal of the domain, or one the permission check made, as its envelope. */
        static Response refusal(MemoryException e, RestCall call, VerbSurface verbs,
                                CallerActor caller) {
            PlatformLog.RefusalCode code = PlatformLog.RefusalCode.of(e.reason());
            PlatformLog.refused(code);
            if (e.reason() == MemoryException.Reason.SESSION_NOT_BOUND) {
                // Not the caller's: the read contract could not be bound for
                // this session, and no retry of theirs will fix it (C13.3).
                PlatformLog.sessionNotBound(code);
            }
            AssistantVerb verb = verbOf(call);
            RefusalCatalogue.Entry reason = RefusalCatalogue.of(RefusalCode.of(e.reason()));
            int status = reason.code().status();
            // A code the assistant surface does not answer is worded in the
            // generic form, naming the call as the caller's surface names it:
            // that form at least says what it was, rather than wording it in a
            // vocabulary it has no entry in.
            if (!call.assistant() || reason.reach() != RefusalCatalogue.Reach.BOTH) {
                return answer(status, Payloads.RefusalPayload.of(verb, e, call.named(verb)),
                    null);
            }
            return answer(status, AssistantRefusals.of(verb, e, reason,
                seen(call, verbs, caller, Optional.of(e))), null);
        }
    }

    /**
     * A call the permission check refused: the method declares a permission
     * the call does not hold, or the call may address no scope. The check has
     * decided; the answer is the service's own code for it, chosen once for
     * both surfaces by {@link PermissionRefusal} from the facts the check read,
     * in the envelope and with the status every domain refusal has. It is not
     * the security layer's bare 403: that is the answer to a call nobody
     * authenticated, and this one was authenticated and refused.
     *
     * <p>A scope outside the call's set is not answered here. The check answers
     * it with the framework's not-found, which {@link Unexpected} turns into
     * the one {@code NOT_FOUND} every absent or invisible object has.
     */
    @Provider
    public static class Denied implements ExceptionMapper<ForbiddenException> {

        @Inject RestCall call;
        @Inject VerbSurface verbs;
        @Inject CallerActor caller;
        @Inject CurrentCallFacts facts;

        @Override
        public Response toResponse(ForbiddenException refused) {
            return Domain.refusal(PermissionRefusal.of(facts.find()), call, verbs, caller);
        }
    }

    /**
     * Everything that is no refusal (C8.3). A {@link WebApplicationException}
     * is the framework's own answer: a route that does not exist is
     * {@code NOT_FOUND}, byte for byte the one of an absent entry; a method the
     * route does not take is {@code VERB_NOT_CARRIED} with the route's
     * {@code Allow} and the verbs carried at the address. Every other status of
     * the framework, the security layer's among them, goes back unchanged (the
     * refusal envelope does not cover authentication). Anything else is a defect on our
     * side, logged once with a reference and answered with it.
     *
     * <p>Registered for {@code Throwable} and therefore chosen only where no
     * mapper of a nearer type exists: the three refusal types above, and the
     * framework's own mappers for its security exceptions, keep theirs.
     */
    @Provider
    public static class Unexpected implements ExceptionMapper<Throwable> {

        @Inject RestCall call;
        @Context UriInfo uri;

        @Override
        public Response toResponse(Throwable failure) {
            if (failure instanceof WebApplicationException framework) {
                Response given = framework.getResponse();
                return switch (given.getStatus()) {
                    case 404 -> answer(404, Payloads.RefusalPayload.notFound(), null);
                    case 405 -> methodNotCarried(given);
                    default -> given;
                };
            }
            Optional<AssistantVerb> verb = call.verb();
            String reference = UnexpectedFailures.logged(
                verb.map(AssistantVerb::verbName).orElse(null), failure);
            return answer(500, Payloads.RefusalPayload.unexpected(verb, verb.map(call::named),
                reference), null);
        }

        /**
         * The framework's 405 in the envelope: the verbs carried at the
         * address where it is one, and the route's methods in {@code Allow}.
         * The framework's own {@code Allow} is taken where it sends one; where
         * it does not, the depth's methods are this surface's.
         */
        private Response methodNotCarried(Response given) {
            Optional<CustomMethod.Depth> depth = depthOf(uri.getPath());
            String allow = given.getHeaderString(HttpHeaders.ALLOW);
            if (allow == null) {
                allow = depth.map(CustomMethod.Depth::allow).orElse(null);
            }
            List<String> accepts = depth.map(CustomMethod.Depth::carried).orElse(List.of())
                .stream().map(call::named).toList();
            return answer(405, Payloads.RefusalPayload.of(
                new SurfaceException(SurfaceException.Reason.VERB_NOT_CARRIED),
                Optional.empty(), accepts), allow);
        }

        /** The depth of a REST path below {@code /api}: a scope, a collection, an entry. */
        private static Optional<CustomMethod.Depth> depthOf(String path) {
            String[] segments = (path.startsWith("/") ? path.substring(1) : path).split("/", -1);
            if (!"api".equals(segments[0])) {
                return Optional.empty();
            }
            return switch (segments.length) {
                case 2 -> Optional.of(CustomMethod.Depth.SCOPE);
                case 3 -> Optional.of(CustomMethod.Depth.COLLECTION);
                case 4 -> Optional.of(CustomMethod.Depth.ITEM);
                default -> Optional.empty();
            };
        }
    }
}
