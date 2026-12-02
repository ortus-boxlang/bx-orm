/**
 * [BoxLang]
 *
 * Copyright [2023] [Ortus Solutions, Corp]
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package ortus.boxlang.modules.orm.hibernate.id;

import java.security.SecureRandom;
import java.util.UUID;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.id.IdentifierGenerator;

/**
 * The {@code generator="uuid7"} id generator: a time-ordered UUID version 7 (RFC 9562), as a 36-character lowercase string
 * ({@code 019ad3c4-7b2e-7c41-9f3a-5e8d2b6a1c07}), the same text Hibernate stores for a {@code String} UUID id.
 * <p>
 * Layout: the first 48 bits are the Unix time in milliseconds, then the version ({@code 7}), a 12-bit sequence, the
 * variant ({@code 10}) and 62 random bits. Ids made by this JVM always increase, so they sort (as text or as numbers) in
 * creation order, which keeps a primary-key index compact:
 * <ul>
 * <li>Within one millisecond, the 12-bit sequence counts up from a random start (RFC 9562 section 6.2, method 1).</li>
 * <li>If the sequence runs out, or the clock goes back, the time field moves on by one millisecond instead of repeating
 * or going backwards (section 6.2 allows this).</li>
 * </ul>
 * <p>
 * Hibernate's own version 7 strategy can only be chosen through its Java annotation (the {@code mapping.xml} schema bx-orm
 * writes has no version 7 style) and is internal API, so bx-orm generates the value itself.
 *
 * @since 2.1.0
 */
public class UuidV7Generator implements IdentifierGenerator {

	private static final long			serialVersionUID	= 1L;

	/**
	 * The generator name used in entity mappings: {@code property name="id" fieldtype="id" generator="uuid7";}.
	 */
	public static final String			NAME				= "uuid7";

	private static final SecureRandom	RANDOM				= new SecureRandom();

	/**
	 * The largest value of the 12-bit sequence.
	 */
	private static final int			MAX_SEQUENCE		= 0xFFF;

	/**
	 * A new millisecond starts the sequence at a random value at most this high, so at least 2048 more ids fit in that
	 * millisecond before the time field has to move on.
	 */
	private static final int			MAX_SEQUENCE_START	= 0x7FF;

	private static final Object			LOCK				= new Object();
	private static long					lastMillis			= -1L;
	private static int					sequence			= 0;

	@Override
	public Object generate( SharedSessionContractImplementor session, Object object ) {
		return next();
	}

	@Override
	public Class<?> getGeneratedType() {
		return String.class;
	}

	/**
	 * The next version 7 UUID, as a 36-character lowercase string.
	 *
	 * @return The UUID text.
	 */
	public static String next() {
		return nextUUID().toString();
	}

	/**
	 * The next version 7 UUID.
	 *
	 * @return The UUID.
	 */
	public static UUID nextUUID() {
		long	millis;
		int		seq;
		synchronized ( LOCK ) {
			long now = System.currentTimeMillis();
			if ( now > lastMillis ) {
				lastMillis	= now;
				sequence	= RANDOM.nextInt( MAX_SEQUENCE_START + 1 );
			} else if ( sequence < MAX_SEQUENCE ) {
				// Same millisecond, or the clock went back: keep the last time and count up.
				sequence++;
			} else {
				// The sequence is used up for this millisecond: borrow the next one.
				lastMillis++;
				sequence = RANDOM.nextInt( MAX_SEQUENCE_START + 1 );
			}
			millis	= lastMillis;
			seq		= sequence;
		}
		return build( millis, seq, RANDOM.nextLong() );
	}

	/**
	 * Assemble a version 7 UUID from its parts.
	 *
	 * @param millis The Unix time in milliseconds (the low 48 bits are used).
	 * @param seq    The 12-bit sequence.
	 * @param random Random bits (the low 62 are used).
	 *
	 * @return The UUID.
	 */
	static UUID build( long millis, int seq, long random ) {
		long	mostSigBits		= ( ( millis & 0xFFFFFFFFFFFFL ) << 16 ) | ( 0x7L << 12 ) | ( seq & MAX_SEQUENCE );
		long	leastSigBits	= ( random & 0x3FFFFFFFFFFFFFFFL ) | 0x8000000000000000L;
		return new UUID( mostSigBits, leastSigBits );
	}

	/**
	 * The Unix time in milliseconds stored in a version 7 UUID.
	 *
	 * @param uuid The UUID.
	 *
	 * @return The time in milliseconds.
	 */
	public static long timestampOf( UUID uuid ) {
		return uuid.getMostSignificantBits() >>> 16;
	}
}
