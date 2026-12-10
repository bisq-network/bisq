/*
 * This file is part of Bisq.
 *
 * Bisq is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at
 * your option) any later version.
 *
 * Bisq is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.common;

public class BisqException extends RuntimeException {

    public BisqException(Throwable cause) {
        super(cause);
    }

    public BisqException(String format, Object... args) {
        super(toMessage(format, args));
    }

    public BisqException(Throwable cause, String format, Object... args) {
        super(toMessage(format, args), cause);
    }

    // A text without arguments is the message itself. It can contain text of others, such as the ID of an offer.
    private static String toMessage(String format, Object... args) {
        return args.length == 0 ? format : String.format(format, args);
    }
}
