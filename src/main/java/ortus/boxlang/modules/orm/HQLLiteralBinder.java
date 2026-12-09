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
package ortus.boxlang.modules.orm;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Binds the integer literals of HQL comparisons as parameters when Hibernate rejects them.
 * <p>
 * Hibernate 5 compared a literal with any property: {@code p.released = 1} on a boolean, or {@code p.blog = 5} on a
 * many-to-one (the id of the related entity). Hibernate 7 type-checks comparisons and rejects both ("Cannot compare left
 * expression of type 'java.lang.Boolean' with right expression of type 'java.lang.Integer'"), but accepts a parameter in
 * the same place. So when a query fails with that error, the integer literals compared with {@code =}, {@code <>} or
 * {@code !=} are replaced by positional parameters numbered after the query's own, and bound to the same values: a
 * boolean takes 1/0 as true/false, and an association takes the id of the entity.
 * <p>
 * Only HQL Hibernate rejects is rewritten, so valid HQL compiles exactly as written.
 */
final class HQLLiteralBinder {

	/**
	 * HQL with its integer literals replaced by parameters.
	 *
	 * @param hql        The rewritten HQL.
	 * @param values     The literal values, in order: an {@link Integer}, or a {@link Long} when the value needs one.
	 * @param firstIndex The position of the first literal's parameter ({@code ?firstIndex}); the rest follow in order.
	 */
	record Rewrite( String hql, List<Object> values, int firstIndex ) {
	}

	/** Hibernate's error for a comparison of two types it considers incompatible. */
	private static final Pattern	MISMATCH		= Pattern
	    .compile( "Cannot compare left expression of type '([^']+)' with right expression of type '([^']+)'" );

	/** Numbered positional parameters, {@code ?1} to {@code ?n}. */
	private static final Pattern	NUMBERED_PARAM	= Pattern.compile( "\\?(\\d+)" );

	private HQLLiteralBinder() {
	}

	/**
	 * Whether an error is Hibernate rejecting a comparison with an integer, which {@link #rewrite(String)} can fix.
	 *
	 * @param error The error from compiling the HQL.
	 *
	 * @return True when the error, or one of its causes, is that comparison error with an integer on either side.
	 */
	static boolean isLiteralMismatch( Throwable error ) {
		for ( Throwable cause = error; cause != null; cause = cause.getCause() ) {
			Matcher matcher = cause.getMessage() == null ? null : MISMATCH.matcher( cause.getMessage() );
			if ( matcher != null && matcher.find() && ( isInteger( matcher.group( 1 ) ) || isInteger( matcher.group( 2 ) ) ) ) {
				return true;
			}
			if ( cause.getCause() == cause ) {
				break;
			}
		}
		return false;
	}

	private static boolean isInteger( String typeName ) {
		return "java.lang.Integer".equals( typeName ) || "java.lang.Long".equals( typeName );
	}

	/**
	 * Replace each integer literal compared with {@code =}, {@code <>} or {@code !=} by a positional parameter.
	 * <p>
	 * A literal is replaced when it is one whole side of the comparison and the other side is not a literal: in
	 * {@code p.released = 1} and {@code 1 = p.released}, but not in {@code 1 = 1}, {@code p.price = 1.5},
	 * {@code p.count = 1 + 2} or inside a string.
	 *
	 * @param hql HQL whose parameters, if any, are numbered ({@code ?1} to {@code ?n}).
	 *
	 * @return The rewritten HQL and the literal values, or null when there is no such literal.
	 */
	static Rewrite rewrite( String hql ) {
		boolean[]	quoted	= quotedPositions( hql );
		int			next	= highestParameter( hql, quoted ) + 1;
		int			first	= next;
		List<int[]>	ranges	= new ArrayList<>();
		for ( int i = 0; i < hql.length(); i++ ) {
			if ( quoted[ i ] ) {
				continue;
			}
			int length = operatorLength( hql, i );
			if ( length == 0 ) {
				continue;
			}
			int[]	left		= leftOperand( hql, i );
			int[]	right		= rightOperand( hql, i + length );
			boolean	leftInt		= isIntegerLiteral( hql, left ) && standsAlone( hql, left );
			boolean	rightInt	= isIntegerLiteral( hql, right ) && standsAlone( hql, right );
			if ( leftInt && !isLiteral( hql, right ) ) {
				ranges.add( left );
			} else if ( rightInt && !isLiteral( hql, left ) ) {
				ranges.add( right );
			}
			i += length - 1;
		}
		if ( ranges.isEmpty() ) {
			return null;
		}
		StringBuilder	rewritten	= new StringBuilder();
		List<Object>	values		= new ArrayList<>();
		int				copied		= 0;
		for ( int[] range : ranges ) {
			String	literal	= hql.substring( range[ 0 ], range[ 1 ] );
			long	value	= Long.parseLong( literal );
			values.add( value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE ? ( Object ) ( int ) value : ( Object ) value );
			rewritten.append( hql, copied, range[ 0 ] ).append( '?' ).append( next++ );
			copied = range[ 1 ];
		}
		rewritten.append( hql.substring( copied ) );
		return new Rewrite( rewritten.toString(), values, first );
	}

	/**
	 * Mark the characters inside string literals ({@code '...'} or {@code "..."}, with doubled quotes as escapes).
	 */
	private static boolean[] quotedPositions( String hql ) {
		boolean[]	quoted	= new boolean[ hql.length() ];
		char		quote	= 0;
		for ( int i = 0; i < hql.length(); i++ ) {
			char c = hql.charAt( i );
			if ( quote == 0 ) {
				if ( c == '\'' || c == '"' ) {
					quote		= c;
					quoted[ i ]	= true;
				}
				continue;
			}
			quoted[ i ] = true;
			if ( c == quote ) {
				if ( i + 1 < hql.length() && hql.charAt( i + 1 ) == quote ) {
					quoted[ ++i ] = true;
				} else {
					quote = 0;
				}
			}
		}
		return quoted;
	}

	/** The highest {@code ?n} outside string literals, or 0. */
	private static int highestParameter( String hql, boolean[] quoted ) {
		int		highest	= 0;
		Matcher	matcher	= NUMBERED_PARAM.matcher( hql );
		while ( matcher.find() ) {
			if ( !quoted[ matcher.start() ] ) {
				highest = Math.max( highest, Integer.parseInt( matcher.group( 1 ) ) );
			}
		}
		return highest;
	}

	/** The length of the {@code =}, {@code <>} or {@code !=} operator at a position, or 0 when there is none. */
	private static int operatorLength( String hql, int i ) {
		char	c		= hql.charAt( i );
		char	next	= i + 1 < hql.length() ? hql.charAt( i + 1 ) : 0;
		if ( ( c == '<' && next == '>' ) || ( c == '!' && next == '=' ) ) {
			return 2;
		}
		if ( c == '=' ) {
			char previous = i > 0 ? hql.charAt( i - 1 ) : 0;
			// Not the second half of <=, >=, != or ==
			return previous == '<' || previous == '>' || previous == '!' || previous == '=' || next == '=' ? 0 : 1;
		}
		return 0;
	}

	private static boolean isOperandChar( char c ) {
		return Character.isLetterOrDigit( c ) || c == '_' || c == '.' || c == '$' || c == '?' || c == ':';
	}

	/** The start and end of the operand ending before a position (skipping spaces). */
	private static int[] leftOperand( String hql, int end ) {
		int e = end;
		while ( e > 0 && Character.isWhitespace( hql.charAt( e - 1 ) ) ) {
			e--;
		}
		int s = e;
		while ( s > 0 && isOperandChar( hql.charAt( s - 1 ) ) ) {
			s--;
		}
		return new int[] { s, e };
	}

	/** The start and end of the operand starting at a position (skipping spaces). */
	private static int[] rightOperand( String hql, int start ) {
		int s = start;
		while ( s < hql.length() && Character.isWhitespace( hql.charAt( s ) ) ) {
			s++;
		}
		int e = s;
		while ( e < hql.length() && isOperandChar( hql.charAt( e ) ) ) {
			e++;
		}
		return new int[] { s, e };
	}

	private static boolean isIntegerLiteral( String hql, int[] range ) {
		if ( range[ 0 ] >= range[ 1 ] || range[ 1 ] - range[ 0 ] > 18 ) {
			return false;
		}
		for ( int i = range[ 0 ]; i < range[ 1 ]; i++ ) {
			if ( !Character.isDigit( hql.charAt( i ) ) ) {
				return false;
			}
		}
		return true;
	}

	/** Whether an operand is a literal: empty (a string or expression follows), or starting with a digit. */
	private static boolean isLiteral( String hql, int[] range ) {
		return range[ 0 ] >= range[ 1 ] || Character.isDigit( hql.charAt( range[ 0 ] ) );
	}

	/** Whether a literal is the whole operand: not part of arithmetic or a signed number. */
	private static boolean standsAlone( String hql, int[] range ) {
		int before = range[ 0 ] - 1;
		while ( before >= 0 && Character.isWhitespace( hql.charAt( before ) ) ) {
			before--;
		}
		int after = range[ 1 ];
		while ( after < hql.length() && Character.isWhitespace( hql.charAt( after ) ) ) {
			after++;
		}
		return !isArithmetic( before >= 0 ? hql.charAt( before ) : 0 ) && !isArithmetic( after < hql.length() ? hql.charAt( after ) : 0 );
	}

	private static boolean isArithmetic( char c ) {
		return c == '+' || c == '-' || c == '*' || c == '/' || c == '%' || c == '|';
	}
}
